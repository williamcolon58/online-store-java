package store.online.db;

import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.file.Path;

import store.online.db.DBTableMap.TableHeader;
import store.online.db.FixedSizeSerializer.*;
import store.online.utils.list.LinkedList;
import store.online.utils.list.List;

/**
 * 
 * @author Alfredo
 */
public class DBTableMap<K, V> implements DBTable<K, V>, AutoCloseable {

  private static class Entry<K, V> {
    private K key;
    private V value;
    private int state;

    public Entry() {
      this(null, null, EMPTY);
    }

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
      // siempre escribir el estado primero
      buf.putInt(pos, e.state);
      int off = pos + 4;

      // Si el bucket NO está FULL (EMPTY o USED), escribimos ceros crudos
      // en las regiones de key y value para mantener el layout fijo
      if (e.state != FULL) {
        // key zero-fill
        for (int i = 0; i < keyCodec.fixedSize(); i++) {
          buf.put(off + i, (byte) 0);
        }
        // value zero-fill
        int voff = off + keyCodec.fixedSize();
        for (int i = 0; i < valCodec.fixedSize(); i++) {
          buf.put(voff + i, (byte) 0);
        }
        return;
      }

      // FULL: serializamos normalmente
      keyCodec.write(buf, off, e.key);
      valCodec.write(buf, off + keyCodec.fixedSize(), e.value);
    }

    @Override
    public DBTableMap.Entry<K, V> read(MappedByteBuffer buf, int pos) {
      int state = buf.getInt(pos);
      if (state != FULL) {
        // no decodificamos key/value; no se usarán
        return new DBTableMap.Entry<>(null, null, state);
      }
      int off = pos + 4;
      K k = keyCodec.read(buf, off);
      V v = valCodec.read(buf, off + keyCodec.fixedSize());
      return new DBTableMap.Entry<>(k, v, state);
    }
  }

  public static final record TableHeader(int entryCount, int serialCount) {
  }

  private static final int EMPTY = 0;
  private static final int FULL = 1;
  private static final int USED = 2;
  private static final double LOAD = 0.75;

  private HashFunction<K> hashFunction;
  private DiskArray<TableHeader, Entry<K, V>> entries;

  public DBTableMap(Path path,
      int initialCapacity,
      EntrySerializer<K, V> entrySerializer,
      HashFunction<K> hashFunction) throws IOException {
    if (initialCapacity < 1)
      throw new IllegalArgumentException("Capacity must be at least 1");
    if (hashFunction == null)
      throw new IllegalArgumentException("Hash function cannot be null");

    // Initialize and create disk array
    this.hashFunction = hashFunction;
    TableHeaderSerializer headerSer = new TableHeaderSerializer();
    this.entries = new DiskArray<>(path, initialCapacity, headerSer, entrySerializer);

    // Normaliza el header (por claridad)
    if (this.entries.header() == null) {
      this.entries.setHeader(new TableHeader(0, 0));
    }

  }

  // ---- Helpers ----
  private int capacity() { return entries.capacity(); }

  private int indexFor(K key) {
    int h = hashFunction.hashCode(key);
    if (h < 0) h = -h;
    int cap = capacity();
    return cap == 0 ? 0 : (h % cap);
  }

  private TableHeader hdr() { return entries.header(); }
  private void setHdr(TableHeader h) { entries.setHeader(h); }

  // private double lf() {
  //   TableHeader h = hdr();
  //   return capacity() == 0 ? 0.0 : (h.entryCount() / (double) capacity());
  // }

  private void ensureCapacityForInsert() {
    // Si al insertar 1 más, superamos LOAD → crece a 2x
    if (hdr().entryCount() + 1 > (int) (capacity() * LOAD)) {
      try {
        rehash(Math.max(2, capacity() * 2));
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
    }
  }

  private void rehash(int newCap) throws IOException {
    // 1) Copiar FULL en RAM
    List<Entry<K,V>> items = new LinkedList<>();
    for (int i = 0; i < capacity(); i++) {
      Entry<K,V> e = entries.get(i);
      if (e != null && e.state == FULL) {
        items.add(new Entry<>(e.key, e.value, FULL));
      }
    }

    // 2) Grow backing store
    entries.grow(newCap);

    // 3) Limpiar todo a EMPTY
    for (int i = 0; i < capacity(); i++) {
      entries.set(i, new Entry<>(null, null, EMPTY));
    }

    // 4) Reinsertar SIN tocar contadores (es la misma data)
    for (Entry<K,V> it : items) {
      insertWithoutCounters(it.key, it.value);
    }
  }

  // Inserta en tabla sin tocar entryCount/serialCount (solo para rehash)
  private void insertWithoutCounters(K key, V value) {
    int home = indexFor(key);
    int firstUsed = -1;

    for (int step = 0; step < capacity(); step++) {
      int i = (home + step) % capacity();
      Entry<K,V> e = entries.get(i);

      if (e == null || e.state == EMPTY) {
        int target = (firstUsed != -1) ? firstUsed : i;
        entries.set(target, new Entry<>(key, value, FULL));
        return;
      } else if (e.state == USED) {
        if (firstUsed == -1) firstUsed = i;
      } else { // FULL
        if (e.key != null && e.key.equals(key)) {
          entries.set(i, new Entry<>(key, value, FULL)); // replace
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
      Entry<K,V> e = entries.get(i);

      if (e == null || e.state == EMPTY) {
        return null; // no existe
      } else if (e.state == FULL) {
        if (e.key != null && e.key.equals(key)) {
          return e.value;
        }
      }
      // USED → sigue buscando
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
      Entry<K,V> e = entries.get(i);

      if (e == null || e.state == EMPTY) {
        int target = (firstUsed != -1) ? firstUsed : i;
        entries.set(target, new Entry<>(key, value, FULL));
        TableHeader h = hdr();
        setHdr(new TableHeader(h.entryCount() + 1, h.serialCount() + 1));
        return;
      } else if (e.state == USED) {
        if (firstUsed == -1) firstUsed = i;
      } else { // FULL
        if (e.key != null && e.key.equals(key)) {
          entries.set(i, new Entry<>(key, value, FULL)); // update
          return;
        }
      }
    }

    // ⬇⬇ ESTA PARTE DEBE QUEDAR **DENTRO** DEL MÉTODO, DESPUÉS DEL FOR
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
      Entry<K,V> e = entries.get(i);

      if (e == null || e.state == EMPTY) {
        return null;
      } else if (e.state == FULL) {
        if (e.key != null && e.key.equals(key)) {
          V old = e.value;
          // Convertir a tombstone
          entries.set(i, new Entry<>(null, null, USED));
          TableHeader h = hdr();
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
      Entry<K,V> e = entries.get(i);
      if (e != null && e.state == FULL) out.add(e.key);
    }
    return out;
  }

  @Override
  public List<V> getValues() {
    List<V> out = new LinkedList<>();
    for (int i = 0; i < capacity(); i++) {
      Entry<K,V> e = entries.get(i);
      if (e != null && e.state == FULL) out.add(e.value);
    }
    return out;
  }

  @Override
  public TableHeader header() {
    return entries.header();
  }

  @Override
  public void clear() {
    for (int i = 0; i < capacity(); i++) {
      entries.set(i, new Entry<>(null, null, EMPTY));
    }
    TableHeader h = hdr();
    setHdr(new TableHeader(0, h.serialCount()));

  }

  /**
   * Closes the underlying channel/mapping resources.
   *
   * @throws IOException if closing the backing file/channel fails
   */
  @Override
  public void close() throws IOException {
    entries.close();
  }
}