package store.online.db;

import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.file.Path;

import store.online.db.FixedSizeSerializer.*;
import store.online.db.FixedSizeSerializer.FixedElementSerializer;
import store.online.utils.list.LinkedList;
import store.online.utils.list.List;

/*
 * Tabla hash persistente con direccionamiento abierto almacenada en disco.
 * Formato del archivo (little-endian):
 *   [capacity:int][TableHeader:8 bytes][Bucket0][Bucket1]...[BucketN-1]
 * donde cada bucket es:
 *   [state:int][key:fixed][value:fixed]
 *
 *   <li><b>state</b>: 0=EMPTY, 1=FULL, 2=USED.
 *   Rehash cuando (entryCount+1) ; capacity * LOAD.
 *   Actualizar un valor existente <i>no</i> cambia los contadores del header.
 *
 *
 * @param <K> tipo de la llave 
 * @param <V> tipo del valor
 * @author Juan 
 */

public class DBTableMap<K, V> implements DBTable<K, V>, AutoCloseable {

  private static class Entry<K, V> {
    private K key;
    private V value;
    private int state;

    public Entry() {
      this(null, null, EMPTY);
    }

    /*
    * Entrada lógica de la tabla .
    * Se serializa como: {@code [state:int][key][value]}.
    */ 
    public Entry(K key, V value, int state) {
      this.key = key;
      this.value = value;
      this.state = state;
    }

    public K getKey() {
      return key;
    }

    public V getValue() {
      return value;
    }
  }

  /*
  * Serializador de buckets con tamaño fijo: {@code [state:int][key:fixed][value:fixed]}.
  * Cuando {@code state != FULL} se rellenan con ceros las regiones de key y value.
  */    
  public static final class EntrySerializer<K, V> implements FixedElementSerializer<DBTableMap.Entry<K, V>> {

    private final FixedElementSerializer<K> keyCodec;
    private final FixedElementSerializer<V> valCodec;

    public EntrySerializer(FixedElementSerializer<K> keyCodec, FixedElementSerializer<V> valCodec) {
      if (keyCodec == null || valCodec == null)
        throw new IllegalArgumentException("Codecs cannot be null");
      this.keyCodec = keyCodec;
      this.valCodec = valCodec;
    }

    @Override
    public int fixedSize() {
      return 4 + keyCodec.fixedSize() + valCodec.fixedSize() ; 
    }

    @Override
    public void write(MappedByteBuffer buf, int pos, DBTableMap.Entry<K, V> e) {
      buf.putInt(pos, e.state);
      int off_set = pos + 4;

      if (e.state != FULL) {
        for (int i = 0; i < keyCodec.fixedSize(); i++) {
          buf.put(off_set + i, (byte) 0);
        }
        int value_offset = off_set + keyCodec.fixedSize();
        for (int i = 0; i < valCodec.fixedSize(); i++) {
          buf.put(value_offset + i, (byte) 0);
        }
        return;
      }

      keyCodec.write(buf, off_set, e.key);
      valCodec.write(buf, off_set + keyCodec.fixedSize(), e.value);
    }

    @Override
    public DBTableMap.Entry<K, V> read(MappedByteBuffer buf, int pos) {
      int state = buf.getInt(pos);
      if (state != FULL) {
        return new DBTableMap.Entry<>(null, null, state);
      }
      int off = pos + 4;
      K k = keyCodec.read(buf, off);
      V v = valCodec.read(buf, off + keyCodec.fixedSize());
      return new DBTableMap.Entry<>(k, v, state);
    }
  }

  // Encabezado de la tabla: {@code [entryCount:int][serialCount:int]}.
  public static final record TableHeader(int entryCount, int serialCount) {
  }

  //bucket vacio = 0, bucket lleno = 1, bucket usado = 2
  private static final int EMPTY = 0;
  private static final int FULL = 1;
  private static final int USED = 2;
  private static final double LOAD = 0.75;

  // Hash function para las llaves
  private HashFunction<K> hash_function;
  // Arreglo en disco de entradas
  private DiskArray<TableHeader, Entry<K, V>> entradas;

  /*
  * Crea una tabla hash persistente sobre el archivo indicado.
  *
  * @param path ruta del archivo .db
  * @param initialCapacity capacidad inicial (número de buckets, >= 1)
  * @param entrySerializer serializador fijo de los buckets (state+key+value)
  * @param hashFunction función hash para llaves
  * @throws IOException si falla el mapeo o la creación/lectura del archivo
  */
  public DBTableMap(Path path,
      int initialCapacity,
      EntrySerializer<K, V> entrySerializer,
      HashFunction<K> hashFunction) throws IOException {
    if (initialCapacity < 1)
      throw new IllegalArgumentException("Capacity must be at least 1");
    if (hashFunction == null)
      throw new IllegalArgumentException("Hash function cannot be null");

    this.hash_function = hashFunction;
    TableHeaderSerializer headerSer = new TableHeaderSerializer();
    this.entradas = new DiskArray<>(path, initialCapacity, headerSer, entrySerializer);

    if (this.entradas.header() == null) {
      this.entradas.setHeader(new TableHeader(0, 0));
    }

  }

  private int capacity() { return entradas.capacity(); }

  private int indexFor(K key) {
    int h = hash_function.hashCode(key);
    if (h < 0) h = -h;
    int cap = capacity();
    return cap == 0 ? 0 : (h % cap);
  }

  private TableHeader getHeader() { return entradas.header(); }
  private void setHdr(TableHeader h) { entradas.setHeader(h); }

  private void ensureCapacityForInsert() { 
    if (getHeader().entryCount() + 1 > (int) (capacity() * LOAD)) {
      try {
        rehash(Math.max(2, capacity() * 2));
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
    }
  }

  private void rehash(int capacidad_nueva) throws IOException {
    List<Entry<K,V>> items = new LinkedList<>();
    for (int i = 0; i < capacity(); i++) {
      Entry<K,V> e = entradas.get(i);
      if (e != null && e.state == FULL) {
        items.add(new Entry<>(e.key, e.value, FULL));
      }
    }

    entradas.grow(capacidad_nueva);

    for (int i = 0; i < capacity(); i++) {
      entradas.set(i, new Entry<>(null, null, EMPTY));
    }

    for (Entry<K,V> it : items) {
      insertWithoutCounters(it.key, it.value);
    }
  }

  private void insertWithoutCounters(K key, V value) {
    int home_index = indexFor(key);
    int first_Used = -1;

    for (int step = 0; step < capacity(); step++) {
      int i = (home_index + step) % capacity();
      Entry<K,V> e = entradas.get(i);

      if (e == null || e.state == EMPTY) {
        int target = (first_Used != -1) ? first_Used : i;
        entradas.set(target, new Entry<>(key, value, FULL));
        return;
      } else if (e.state == USED) {
        if (first_Used == -1) first_Used = i;
      } else { 
        if (e.key != null && e.key.equals(key)) {
          entradas.set(i, new Entry<>(key, value, FULL)); 
          return;
        }
      }
    }
    throw new IllegalStateException("Insert failed during rehash (table full)");
  }

  @Override
  public V get(K key) {
    int home = indexFor(key);
    for (int step = 0; step < capacity(); step++) {
      int i = (home + step) % capacity();
      Entry<K,V> e = entradas.get(i);

      if (e == null || e.state == EMPTY) {
        return null; 
      } else if (e.state == FULL) {
        if (e.key != null && e.key.equals(key)) {
          return e.value;
        }
      }
    }
    return null;
  }

    @Override
    public void put(K key, V value) {
    ensureCapacityForInsert();

    int home = indexFor(key);
    int firstUsed = -1;

    for (int step = 0; step < capacity(); step++) {
      int i = (home + step) % capacity();
      Entry<K,V> e = entradas.get(i);

      if (e == null || e.state == EMPTY) {
        int target = (firstUsed != -1) ? firstUsed : i;
        entradas.set(target, new Entry<>(key, value, FULL));
        TableHeader h = getHeader();
        setHdr(new TableHeader(h.entryCount() + 1, h.serialCount() + 1));
        return;
      } else if (e.state == USED) {
        if (firstUsed == -1) firstUsed = i;
      } else { 
        if (e.key != null && e.key.equals(key)) {
          entradas.set(i, new Entry<>(key, value, FULL)); 
          return;
        }
      }
    }
    try {
      rehash(Math.max(2, capacity() * 2));
    } catch (IOException ex) {
      throw new RuntimeException(ex);
    }
    put(key, value);
  }


  @Override
  public V remove(K key) {
    int home = indexFor(key);
    for (int step = 0; step < capacity(); step++) {
      int i = (home + step) % capacity();
      Entry<K,V> e = entradas.get(i);

      if (e == null || e.state == EMPTY) {
        return null;
      } else if (e.state == FULL) {
        if (e.key != null && e.key.equals(key)) {
          V old = e.value;

          entradas.set(i, new Entry<>(null, null, USED));
          TableHeader h = getHeader();
          setHdr(new TableHeader(h.entryCount() - 1, h.serialCount()));
          return old;
        }
      }
    }
    return null;

  }

  @Override
  public boolean containsKey(K key) {
    return get(key) != null;
  }

  @Override
  public List<K> getKeys() {
    List<K> out = new LinkedList<>();
    for (int i = 0; i < capacity(); i++) {
      Entry<K,V> e = entradas.get(i);
      if (e != null && e.state == FULL) out.add(e.key);
    }
    return out;
  }

  @Override
  public List<V> getValues() {
    List<V> out = new LinkedList<>();
    for (int i = 0; i < capacity(); i++) {
      Entry<K,V> e = entradas.get(i);
      if (e != null && e.state == FULL) out.add(e.value);
    }
    return out;
  }

  @Override
  public TableHeader header() {
    return entradas.header();
  }

  @Override
  public void clear() {
    for (int i = 0; i < capacity(); i++) {
      entradas.set(i, new Entry<>(null, null, EMPTY));
    }
    TableHeader h = getHeader();
    setHdr(new TableHeader(0, h.serialCount()));

  }

  /**
   * Closes the underlying channel/mapping resources.
   *
   * @throws IOException if closing the backing file/channel fails
   */
  @Override
  public void close() throws IOException {
    entradas.close();
  }
}