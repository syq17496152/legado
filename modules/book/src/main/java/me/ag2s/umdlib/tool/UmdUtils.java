
package me.ag2s.umdlib.tool;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Random;
import java.util.zip.Inflater;
import java.nio.charset.StandardCharsets;


public class UmdUtils {

    private static final int EOF = -1;
    private static final int BUFFER_SIZE = 8 * 1024;

    /** T0-14：解压输出上限（防解压炸弹把内存打满）。 */
    private static final long MAX_OUTPUT_BYTES = 64L * 1024L * 1024L;


    /**
     * 将字符串编码成Unicode形式的byte[]
     *
     * @param s 要编码的字符串
     * @return 编码好的byte[]
     */
    public static byte[] stringToUnicodeBytes(String s) {
        if (s == null) {
            throw new NullPointerException();
        }

        return s.getBytes(StandardCharsets.UTF_16LE);
    }

    /**
     * 将编码成Unicode形式的byte[]解码成原始字符串
     *
     * @param bytes 编码成Unicode形式的byte[]
     * @return 原始字符串
     */
    public static String unicodeBytesToString(byte[] bytes) {
        //修复一些文件属性空值的问题
        if (bytes==null){
            return "";
        }
        return new String(bytes, StandardCharsets.UTF_16LE);
    }

    /**
     * 将byte[]转化成Hex形式
     *
     * @param bArr byte[]
     * @return 目标HEX字符串
     */
    public static String toHex(byte[] bArr) {
        StringBuilder sb = new StringBuilder(bArr.length);
        String sTmp;

        for (int i = 0; i < bArr.length; i++) {
            sTmp = Integer.toHexString(0xFF & bArr[i]);
            if (sTmp.length() < 2)
                sb.append(0);
            sb.append(sTmp.toUpperCase());
        }

        return sb.toString();
    }

    /**
     * 解压缩zip的byte[]
     *
     * @param compress zippered byte[]
     * @return decompressed byte[]
     * @throws Exception 解码时失败时
     */
    public static byte[] decompress(byte[] compress) throws Exception {
        // T0-14：原实现在 inflate 返回 0 时既不判 needsInput/needsDictionary 也不 break，
        // 截断输入会永久自旋占满单核（ANR）；且 inflater.end() 不在 finally（异常即泄漏 native 内存）
        if (compress == null || compress.length == 0) {
            throw new IOException("UMD 压缩数据为空");
        }
        Inflater inflater = new Inflater();
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(64, compress.length * 2));
        try {
            inflater.setInput(compress);
            byte[] buff = new byte[BUFFER_SIZE];
            while (!inflater.finished()) {
                int count = inflater.inflate(buff);
                if (count > 0) {
                    baos.write(buff, 0, count);
                    if (baos.size() > MAX_OUTPUT_BYTES) {
                        throw new IOException("UMD 解压内容超过上限：" + MAX_OUTPUT_BYTES + " 字节");
                    }
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    throw new IOException("UMD 压缩数据不完整");
                } else {
                    // 既未 finished 又无法产出：继续循环只会空转（原死循环根因）
                    throw new IOException("UMD 解压无进展（数据损坏）");
                }
            }
        } finally {
            inflater.end();
        }
        return baos.toByteArray();
    }


    public static void saveFile(File f, byte[] content) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            BufferedOutputStream bos = new BufferedOutputStream(fos);
            bos.write(content);
            bos.flush();
        }
    }

    public static byte[] readFile(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            BufferedInputStream bis = new BufferedInputStream(fis);
            int ch;
            while ((ch = bis.read()) >= 0) {
                baos.write(ch);
            }
            baos.flush();
            return baos.toByteArray();
        }
    }

    private static final Random random = new Random();

    public static byte[] genRandomBytes(int len) {
        if (len <= 0) {
            throw new IllegalArgumentException("Length must > 0: " + len);
        }
        byte[] ret = new byte[len];
        for (int i = 0; i < ret.length; i++) {
            ret[i] = (byte) random.nextInt(256);
        }
        return ret;
    }

}
