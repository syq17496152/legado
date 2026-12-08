package me.ag2s.umdlib.tool;


import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

public class StreamReader {
    private final InputStream is;

    public long getOffset() {
        return offset;
    }

    public void setOffset(long offset) {
        this.offset = offset;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }

    private long offset;
    private long size;

    private void incCount(long value) {
        long temp = offset + value;
        // T1-16：原实现强转 int，超过 2GB 的流会变负数；这里保留 long 并只在溢出时封顶
        offset = temp < 0 ? Long.MAX_VALUE : temp;
    }

    /**
     * T1-16：循环读满缓冲区；短读/流结束直接抛 `EOFException`。
     * 原实现忽略 `read` 返回值，短读后数组尾部是 0 却仍按请求长度推进 ⇒ 解析出「合法」的零字节（乱码）。
     */
    private void readFully(byte[] b) throws IOException {
        readFully(b, 0, b.length);
    }

    private void readFully(byte[] b, int off, int len) throws IOException {
        int read = 0;
        while (read < len) {
            int n = is.read(b, off + read, len - read);
            if (n < 0) {
                throw new EOFException("UMD 数据不完整（已读 " + read + "/" + len + " 字节）");
            }
            read += n;
        }
    }

    public StreamReader(InputStream inputStream) throws IOException {
        this.is = inputStream;
        //this.size=inputStream.getChannel().size();
    }

    public short readUint8() throws IOException {
        byte[] b = new byte[1];
        readFully(b);
        incCount(1);
        return (short) ((b[0] & 0xFF));

    }

    public byte readByte() throws IOException {
        byte[] b = new byte[1];
        readFully(b);
        incCount(1);
        return b[0];
    }

    public byte[] readBytes(int len) throws IOException {
        if (len < 0) {
            throw new IllegalArgumentException("Length must > 0: " + len);
        }
        if (len == 0) {
            // T1-16：返回空数组而不是 null（调用方直接解引用会 NPE）
            return new byte[0];
        }
        byte[] b = new byte[len];
        readFully(b);
        incCount(len);
        return b;
    }

    public String readHex(int len) throws IOException {
        if (len < 1) {
            throw new IllegalArgumentException("Length must > 0: " + len);
        }
        byte[] b = new byte[len];
        readFully(b);
        incCount(len);
        return UmdUtils.toHex(b);
    }

    public short readShort() throws IOException {
        byte[] b = new byte[2];
        readFully(b);
        incCount(2);
        short x = (short) (((b[0] & 0xFF) << 8) | ((b[1] & 0xFF) << 0));
        return x;
    }

    public short readShortLe() throws IOException {
        byte[] b = new byte[2];
        readFully(b);
        incCount(2);
        short x = (short) (((b[1] & 0xFF) << 8) | ((b[0] & 0xFF) << 0));
        return x;
    }

    public int readInt() throws IOException {
        byte[] b = new byte[4];
        readFully(b);
        incCount(4);
        int x = ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) |
                ((b[2] & 0xFF) << 8) | ((b[3] & 0xFF) << 0);
        return x;
    }

    public int readIntLe() throws IOException {
        byte[] b = new byte[4];
        readFully(b);
        incCount(4);
        int x = ((b[3] & 0xFF) << 24) | ((b[2] & 0xFF) << 16) |
                ((b[1] & 0xFF) << 8) | ((b[0] & 0xFF) << 0);
        return x;
    }

    public void skip(int len) throws IOException {
        readBytes(len);
    }


    public byte[] read(byte[] b) throws IOException {
        readFully(b);
        incCount(b.length);
        return b;
    }

    public byte[] read(byte[] b, int off, int len) throws IOException {
        readFully(b, off, len);
        incCount(len);
        return b;
    }


}
