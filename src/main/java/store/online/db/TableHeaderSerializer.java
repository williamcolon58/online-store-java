package store.online.db;

import java.nio.MappedByteBuffer;


/*
 * Serializador del header de la tabla hash persistente.
 * Estructura en disco (8 bytes, little-endian):
 * [entryCount:int][serialCount:int]
 *   <li><b>entryCount</b>: número actual de entradas FULL almacenadas.
 *   <li><b>serialCount</b>: número histórico de inserciones únicas
 *       (no se incrementa en actualizaciones ni rehash).
 *
 * Este serializador se usa por {@link DBTableMap} para codificar y decodificar
 * el encabezado de la tabla dentro del archivo manejado por {@link DiskArray}.
 *
 * @author Juan
 */
public final class TableHeaderSerializer
    implements FixedSizeSerializer.FixedElementSerializer<DBTableMap.TableHeader> {

    @Override
    public int fixedSize() {return 8;}

    @Override
    public void write(MappedByteBuffer buf, int pos, DBTableMap.TableHeader v) {
        buf.putInt(pos, v.entryCount());
        buf.putInt(pos + 4, v.serialCount());
    }   

    @Override
    public DBTableMap.TableHeader read(MappedByteBuffer buf, int pos) {
        int entryCount = buf.getInt(pos);
        int serialCount = buf.getInt(pos + 4);
        return new DBTableMap.TableHeader(entryCount, serialCount);
    }
}