package com.github.unidbg.linux.android.dvm.apk;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ApkFilePackageNameTest {
    private static final String PACKAGE = "re.lab.app01";
    // 资源表头之后只有一个字节，无法读取下一个块头。
    private static final byte[] TRUNCATED_TABLE = {2, 0, 12, 0, 13, 0, 0, 0, 0, 0, 0, 0, 1};

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void normalApkUsesCachedMetadata() throws Exception {
        File file = apk(manifest(true), null);
        ApkFile apk = new ApkFile(file);
        assertEquals(PACKAGE, apk.getPackageName());
        Files.delete(file.toPath());
        assertEquals(PACKAGE, apk.getPackageName());
    }

    @Test
    public void readsBinaryManifestWhenResourcesFail() throws Exception {
        for (boolean utf8 : new boolean[]{true, false}) {
            File file = apk(manifest(utf8), TRUNCATED_TABLE);
            try (net.dongliu.apk.parser.ApkFile full = new net.dongliu.apk.parser.ApkFile(file)) {
                assertThrows(BufferUnderflowException.class, full::getApkMeta);
            }
            assertEquals(PACKAGE, new ApkFile(file).getPackageName());
        }
    }

    @Test
    public void rethrowsResourceFailureWhenManifestAttributeOverrunsChunk() throws Exception {
        byte[] data = manifest(true);
        ByteBuffer xml = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int root = 8 + xml.getInt(12);
        xml.putShort(root + 28, (short) 2); // 第二个属性会越过根元素块，进入结束标签。
        ApkFile apk = new ApkFile(apk(data, TRUNCATED_TABLE));
        BufferUnderflowException original = assertThrows(BufferUnderflowException.class, apk::getPackageName);
        assertTrue(Arrays.stream(original.getStackTrace())
                .anyMatch(frame -> frame.getClassName().endsWith(".ResourceTableParser")));
    }

    @Test
    public void missingManifestKeepsNullResult() throws Exception {
        assertNull(new ApkFile(apk(null, null)).getPackageName());
    }

    private File apk(byte[] manifest, byte[] resources) throws Exception {
        File file = temp.newFile();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            if (manifest != null) {
                zip.putNextEntry(new ZipEntry("AndroidManifest.xml"));
                zip.write(manifest);
                zip.closeEntry();
            }
            if (resources != null) {
                zip.putNextEntry(new ZipEntry("resources.arsc"));
                zip.write(resources);
                zip.closeEntry();
            }
        }
        return file;
    }

    private static byte[] manifest(boolean utf8) {
        String[] strings = {"manifest", "package", PACKAGE};
        ByteBuffer out = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
        header(out, 3, 8, 0);
        int pool = out.position();
        header(out, 1, 28, 0);
        int stringsStart = 28 + 4 * strings.length;
        out.putInt(strings.length).putInt(0).putInt(utf8 ? 0x100 : 0).putInt(stringsStart).putInt(0);
        out.position(pool + stringsStart);
        for (int i = 0; i < strings.length; i++) {
            String s = strings[i];
            out.putInt(pool + 28 + 4 * i, out.position() - pool - stringsStart);
            if (utf8) {
                byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
                out.put((byte) s.length()).put((byte) bytes.length).put(bytes).put((byte) 0);
            } else {
                out.putShort((short) s.length()).put(s.getBytes(StandardCharsets.UTF_16LE)).putShort((short) 0);
            }
        }
        out.position((out.position() + 3) & ~3);
        out.putInt(pool + 4, out.position() - pool);
        header(out, 0x102, 16, 56);
        out.putInt(1).putInt(-1).putInt(-1).putInt(0); // 行号、注释、命名空间、根元素名
        out.putShort((short) 20).putShort((short) 20).putShort((short) 1);
        out.putShort((short) 0).putShort((short) 0).putShort((short) 0);
        out.putInt(-1).putInt(1).putInt(-1); // 无命名空间的 package，无原始文本
        out.putShort((short) 8).put((byte) 0).put((byte) 3).putInt(2);
        header(out, 0x103, 16, 24);
        out.putInt(1).putInt(-1).putInt(-1).putInt(0);
        out.putInt(4, out.position());
        return Arrays.copyOf(out.array(), out.position());
    }

    private static void header(ByteBuffer out, int type, int headerSize, int size) {
        out.putShort((short) type).putShort((short) headerSize).putInt(size);
    }
}
