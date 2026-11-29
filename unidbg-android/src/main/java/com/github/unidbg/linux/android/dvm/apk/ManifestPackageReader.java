package com.github.unidbg.linux.android.dvm.apk;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/** 仅解码二进制 Manifest 根元素的字面量包名。 */
final class ManifestPackageReader {
    private ManifestPackageReader() {
    }

    static String read(byte[] data) {
        if (data == null || data.length < 8) {
            return null;
        }
        ByteBuffer xml = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (u16(xml, 0) != 3 || u16(xml, 2) != 8 || xml.getInt(4) != data.length) {
            return null;
        }
        StringPool strings = null;
        for (int pos = 8; pos <= data.length - 8;) {
            int type = u16(xml, pos);
            int header = u16(xml, pos + 2);
            int size = xml.getInt(pos + 4);
            if (header < 8 || size < header || size > data.length - pos) {
                return null;
            }
            xml.position(pos);
            ByteBuffer chunk = xml.slice().order(ByteOrder.LITTLE_ENDIAN);
            chunk.limit(size);
            switch (type) {
                case 0x0001: // 字符串池
                    if (strings != null || header < 28) {
                        return null;
                    }
                    strings = new StringPool(chunk, header);
                    break;
                case 0x0180: // 资源 ID 映射
                    break;
                case 0x0100: // 命名空间声明
                    if (header < 16 || size - header < 8) {
                        return null;
                    }
                    break;
                case 0x0102: // 首个起始元素即根元素
                    return strings == null ? null : packageAttribute(chunk, header, strings);
                default:
                    return null;
            }
            pos += size;
        }
        return null;
    }

    private static String packageAttribute(ByteBuffer chunk, int header, StringPool strings) {
        int body = chunk.limit() - header;
        if (header < 16 || body < 20 || chunk.getInt(header) != -1 ||
                !"manifest".equals(strings.get(chunk.getInt(header + 4), 8))) {
            return null;
        }
        int start = u16(chunk, header + 8);
        int stride = u16(chunk, header + 10);
        int count = u16(chunk, header + 12);
        if (start < 20 || stride < 20 || start + (long) stride * count > body) {
            return null;
        }
        for (int i = 0; i < count; i++) {
            int attr = header + start + i * stride;
            if (chunk.getInt(attr) == -1 && "package".equals(strings.get(chunk.getInt(attr + 4), 7))) {
                if (u16(chunk, attr + 12) != 8 || chunk.get(attr + 15) != 3) { // TYPE_STRING
                    return null;
                }
                String value = strings.get(chunk.getInt(attr + 16), Integer.MAX_VALUE);
                return value == null || value.trim().isEmpty() ? null : value;
            }
        }
        return null;
    }

    private static int u16(ByteBuffer buffer, int offset) {
        return Short.toUnsignedInt(buffer.getShort(offset));
    }

    private static final class StringPool {
        final ByteBuffer chunk;
        final int offsets, count, start, end;
        final boolean utf8;

        StringPool(ByteBuffer chunk, int header) {
            this.chunk = chunk;
            offsets = header;
            count = chunk.getInt(8);
            int styles = chunk.getInt(12);
            utf8 = (chunk.getInt(16) & 0x100) != 0;
            start = chunk.getInt(20);
            end = styles == 0 ? chunk.limit() : chunk.getInt(24);
            if (count < 0 || styles < 0 || header + 4L * ((long) count + styles) > start ||
                    start > end || end > chunk.limit()) {
                throw new IllegalArgumentException("Invalid string pool");
            }
        }

        String get(int index, int maxChars) {
            if (index < 0 || index >= count) {
                return null;
            }
            int offset = chunk.getInt(offsets + 4 * index);
            if (offset < 0 || offset >= end - start) {
                return null;
            }
            ByteBuffer bytes = chunk.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            bytes.limit(end);
            bytes.position(start + offset);
            int chars = length(bytes, utf8);
            if (chars > maxChars) {
                return null;
            }
            long size = utf8 ? length(bytes, true) : 2L * chars;
            if (size > bytes.remaining() - (utf8 ? 1 : 2) || (utf8 && size > 3L * chars)) {
                return null;
            }
            int terminator = bytes.position() + (int) size;
            if ((utf8 ? bytes.get(terminator) : bytes.getShort(terminator)) != 0) {
                return null;
            }
            bytes.limit(terminator);
            try {
                String value = (utf8 ? StandardCharsets.UTF_8 : StandardCharsets.UTF_16LE)
                        .newDecoder().decode(bytes).toString();
                return value.length() == chars ? value : null;
            } catch (CharacterCodingException ignored) {
                return null;
            }
        }

        private static int length(ByteBuffer bytes, boolean utf8) {
            if (utf8) {
                int n = Byte.toUnsignedInt(bytes.get());
                return n < 0x80 ? n : ((n & 0x7f) << 8) | Byte.toUnsignedInt(bytes.get());
            }
            int n = Short.toUnsignedInt(bytes.getShort());
            return n < 0x8000 ? n : ((n & 0x7fff) << 16) | Short.toUnsignedInt(bytes.getShort());
        }
    }
}
