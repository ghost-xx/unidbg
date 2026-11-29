package com.github.unidbg.linux.android.dvm;

import com.github.unidbg.AndroidEmulator;
import com.github.unidbg.arm.backend.Unicorn2Factory;
import com.github.unidbg.linux.android.AndroidEmulatorBuilder;
import com.github.unidbg.spi.LibraryFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class BaseVMSplitLibraryTest {
    private static final String APP = "com.example.app";
    private static final String ABI = "arm64-v8a";
    private static final String STANDARD = "config.arm64_v8a.apk";
    private static final String LIB = "libprobe.so";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void searchesPastStandardSplitWithoutLibraryInFilenameOrder() throws IOException {
        File base = apk("base.apk", APP, null, null, 0);
        apk(STANDARD, APP, "config.arm64_v8a", null, 0);
        apk("1-wrong-abi.apk", APP, "config.armeabi_v7a", "armeabi-v7a", 1);
        apk("z.apk", APP, "feature_z", ABI, 2);
        apk("a.apk", APP, "feature_a", ABI, 3);
        folder.newFile("0-broken.apk");
        assertMarker(base, 3);
    }

    @Test
    public void standardSplitPrecedesOtherMatches() throws IOException {
        File base = apk("base.apk", APP, null, null, 0);
        apk("a.apk", APP, "feature", ABI, 1);
        apk(STANDARD, APP, "config.arm64_v8a", ABI, 2);
        assertMarker(base, 2);
    }

    @Test
    public void basePrecedesBothSplits() throws IOException {
        File base = apk("base.apk", APP, null, ABI, 1);
        apk(STANDARD, APP, "config.arm64_v8a", ABI, 2);
        apk("a.apk", APP, "feature", ABI, 3);
        assertMarker(base, 1);
    }

    @Test
    public void rejectsForeignPackagesAndSiblingBaseApks() throws IOException {
        File base = apk("base.apk", APP, null, null, 0);
        apk(STANDARD, APP + ".other", "config.arm64_v8a", ABI, 1);
        apk("feature.apk", APP + ".other", "feature", ABI, 2);
        apk("old-base.apk", APP, null, ABI, 3);
        try (AndroidEmulator emulator = emulator()) {
            assertNull(emulator.createDalvikVM(base).findLibrary(LIB));
        }
    }

    private static AndroidEmulator emulator() {
        return AndroidEmulatorBuilder.for64Bit().addBackendFactory(new Unicorn2Factory(true)).build();
    }

    private static void assertMarker(File base, int expected) throws IOException {
        try (AndroidEmulator emulator = emulator()) {
            LibraryFile library = emulator.createDalvikVM(base).findLibrary(LIB);
            assertNotNull(library);
            assertEquals(expected, library.mapBuffer().get());
        }
    }

    private File apk(String name, String pkg, String split, String abi, int marker) throws IOException {
        File file = folder.newFile(name);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            zip.putNextEntry(new ZipEntry("AndroidManifest.xml"));
            zip.write(manifest(pkg, split));
            zip.closeEntry();
            if (abi != null) {
                zip.putNextEntry(new ZipEntry("lib/" + abi + "/" + LIB));
                zip.write(marker);
                zip.closeEntry();
            }
        }
        return file;
    }

    // 生成仅含 <manifest package="..." [split="..."]/> 的 Android 二进制 XML。
    private static byte[] manifest(String pkg, String split) {
        String[] strings = split == null ? new String[]{"manifest", "package", pkg} :
                new String[]{"manifest", "package", pkg, "split", split};
        int stringBytes = 0;
        for (String s : strings) {
            stringBytes += 3 + s.length(); // 测试字符串都是短 ASCII，两个长度字节加结尾的零字节。
        }
        int stringsStart = 28 + 4 * strings.length;
        int poolSize = stringsStart + ((stringBytes + 3) & ~3);
        int attrCount = (strings.length - 1) / 2;
        int startSize = 36 + 20 * attrCount;
        int size = 8 + poolSize + startSize + 24;
        ByteBuffer xml = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        xml.putInt(0x00080003).putInt(size);
        xml.putInt(0x001c0001).putInt(poolSize).putInt(strings.length).putInt(0)
                .putInt(0x100).putInt(stringsStart).putInt(0);
        int offset = 0;
        for (String s : strings) {
            xml.putInt(offset);
            offset += 3 + s.length();
        }
        for (String s : strings) {
            xml.put((byte) s.length()).put((byte) s.length()).put(s.getBytes(StandardCharsets.US_ASCII)).put((byte) 0);
        }
        xml.position(8 + poolSize);
        xml.putInt(0x00100102).putInt(startSize).putInt(1).putInt(-1).putInt(-1).putInt(0)
                .putShort((short) 20).putShort((short) 20).putShort((short) attrCount)
                .putShort((short) 0).putShort((short) 0).putShort((short) 0);
        for (int name = 1; name < strings.length; name += 2) {
            xml.putInt(-1).putInt(name).putInt(name + 1).putInt(0x03000008).putInt(name + 1);
        }
        xml.putInt(0x00100103).putInt(24).putInt(1).putInt(-1).putInt(-1).putInt(0);
        return xml.array();
    }
}
