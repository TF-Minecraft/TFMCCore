package net.tfminecraft.tfmccore.tutorial;

import java.util.ArrayList;
import java.util.List;

/** Whole blocks of the map from one corner to the other, both included. */
record Box(int x0, int y0, int z0, int x1, int y1, int z1) {
    Box {
        if (x0 > x1 || y0 > y1 || z0 > z1) throw new IllegalArgumentException("the first corner must be the lower one");
    }

    /** Six numbers: the lower corner, then the upper one. */
    static Box parse(String text) {
        String[] parts = text.strip().split("[ ,]+");
        if (parts.length != 6) throw new IllegalArgumentException("borders need six numbers: " + text);
        int[] n = new int[6];
        for (int i = 0; i < 6; i++) n[i] = Integer.parseInt(parts[i]);
        return new Box(n[0], n[1], n[2], n[3], n[4], n[5]);
    }

    boolean contains(double x, double y, double z) {
        return x >= x0 && x < x1 + 1 && y >= y0 && y < y1 + 1 && z >= z0 && z < z1 + 1;
    }

    Box grown(int by) {
        return new Box(x0 - by, y0 - by, z0 - by, x1 + by, y1 + by, z1 + by);
    }

    int width() {
        return x1 - x0 + 1;
    }

    int height() {
        return y1 - y0 + 1;
    }

    int depth() {
        return z1 - z0 + 1;
    }

    int size() {
        return width() * height() * depth();
    }

    int index(int x, int y, int z) {
        return ((y - y0) * depth() + z - z0) * width() + x - x0;
    }

    int x(int index) {
        return x0 + index % width();
    }

    int y(int index) {
        return y0 + index / width() / depth();
    }

    int z(int index) {
        return z0 + index / width() % depth();
    }

    /** The parts of this box that lie in one chunk each. */
    List<Box> chunks() {
        List<Box> parts = new ArrayList<>();
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                parts.add(new Box(Math.max(x0, cx << 4), y0, Math.max(z0, cz << 4),
                        Math.min(x1, (cx << 4) + 15), y1, Math.min(z1, (cz << 4) + 15)));
            }
        }
        return parts;
    }

    /** The chunk of a box from {@link #chunks()}. */
    int chunkX() {
        return x0 >> 4;
    }

    int chunkZ() {
        return z0 >> 4;
    }
}
