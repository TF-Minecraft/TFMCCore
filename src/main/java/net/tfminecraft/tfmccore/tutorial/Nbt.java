package net.tfminecraft.tfmccore.tutorial;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minecraft's binary format as plain values: numbers, strings, lists and maps, and buffers for the arrays, because two
 * buffers with the same content are equal. The Bukkit API has no reader for map files that no world is using.
 */
final class Nbt {
    private Nbt() {}

    /** Reads the one compound a file or chunk consists of. */
    static Map<String, Object> read(DataInput in) throws IOException {
        if (in.readByte() != 10) throw new IOException("this is not Minecraft data");
        in.readUTF();
        return compound(in);
    }

    static void write(DataOutput out, Map<String, Object> value) throws IOException {
        out.writeByte(10);
        out.writeUTF("");
        put(out, value);
    }

    private static Map<String, Object> compound(DataInput in) throws IOException {
        Map<String, Object> values = new LinkedHashMap<>();
        for (byte type = in.readByte(); type != 0; type = in.readByte()) values.put(in.readUTF(), value(in, type));
        return values;
    }

    private static Object value(DataInput in, byte type) throws IOException {
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> {
                byte[] bytes = new byte[in.readInt()];
                in.readFully(bytes);
                yield ByteBuffer.wrap(bytes);
            }
            case 8 -> in.readUTF();
            case 9 -> {
                byte inside = in.readByte();
                int size = in.readInt();
                List<Object> list = new ArrayList<>();
                for (int i = 0; i < size; i++) list.add(value(in, inside));
                yield list;
            }
            case 10 -> compound(in);
            case 11 -> {
                int[] ints = new int[in.readInt()];
                for (int i = 0; i < ints.length; i++) ints[i] = in.readInt();
                yield IntBuffer.wrap(ints);
            }
            case 12 -> {
                long[] longs = new long[in.readInt()];
                for (int i = 0; i < longs.length; i++) longs[i] = in.readLong();
                yield LongBuffer.wrap(longs);
            }
            default -> throw new IOException("unknown kind of data: " + type);
        };
    }

    private static int type(Object value) throws IOException {
        return switch (value) {
            case Byte b -> 1;
            case Short s -> 2;
            case Integer i -> 3;
            case Long l -> 4;
            case Float f -> 5;
            case Double d -> 6;
            case ByteBuffer b -> 7;
            case String s -> 8;
            case List<?> l -> 9;
            case Map<?, ?> m -> 10;
            case IntBuffer i -> 11;
            case LongBuffer l -> 12;
            default -> throw new IOException("cannot be saved: " + value.getClass());
        };
    }

    private static void put(DataOutput out, Object value) throws IOException {
        switch (value) {
            case Byte b -> out.writeByte(b);
            case Short s -> out.writeShort(s);
            case Integer i -> out.writeInt(i);
            case Long l -> out.writeLong(l);
            case Float f -> out.writeFloat(f);
            case Double d -> out.writeDouble(d);
            case String s -> out.writeUTF(s);
            case ByteBuffer bytes -> {
                out.writeInt(bytes.capacity());
                out.write(bytes.array());
            }
            case IntBuffer ints -> {
                out.writeInt(ints.capacity());
                for (int i : ints.array()) out.writeInt(i);
            }
            case LongBuffer longs -> {
                out.writeInt(longs.capacity());
                for (long l : longs.array()) out.writeLong(l);
            }
            case List<?> list -> {
                out.writeByte(list.isEmpty() ? 0 : type(list.getFirst()));
                out.writeInt(list.size());
                for (Object inside : list) put(out, inside);
            }
            default -> {
                for (Map.Entry<String, Object> inside : map(value).entrySet()) {
                    out.writeByte(type(inside.getValue()));
                    out.writeUTF(inside.getKey());
                    put(out, inside.getValue());
                }
                out.writeByte(0);
            }
        }
    }

    // ---- getting at the values ----

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return value == null ? Map.of() : (Map<String, Object>) value;
    }

    /** The compounds of a list, empty when there is no list. */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> maps(Object value) {
        return value == null ? List.of() : (List<Map<String, Object>>) value;
    }

    static int number(Object value) {
        return ((Number) value).intValue();
    }
}
