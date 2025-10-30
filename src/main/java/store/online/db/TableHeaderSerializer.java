package store.online.db;

import java.nio.MappedByteBuffer;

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