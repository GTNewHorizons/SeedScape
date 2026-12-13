package com.gtnewhorizons.seedscape;

import java.util.Arrays;

import com.gtnewhorizons.seedscape.LodMaterials.Palette;

import rwg2.biomes.realistic.RealisticBiomeBase;
import rwg2.util.PerlinNoise;

final class VegetationGenerator {

    private final long seed;
    private final PerlinNoise clearings;
    int[] treeSize, owner;

    VegetationGenerator(long seed) {
        this.seed = seed;
        clearings = new PerlinNoise(seed);
    }

    void reset(int size) {
        if (owner == null || owner.length != size) {
            treeSize = new int[size];
            owner = new int[size];
        }
        Arrays.fill(owner, -1);
    }

    void plant(int i, int x, int z, int width, int stride, RealisticBiomeBase variant, int h, Palette p) {
        long hash = treeHash(seed, x & ~3, z & ~3);
        int mask = 4 - stride;
        if ((x & 3) != ((int) hash & mask) || (z & 3) != ((int) (hash >>> 2) & mask)) return;
        if (h < 66 || h > 235 || (variant == RealisticBiomeBase.snowHills && h > 110)) return;
        float cover = Math.max(0, 1 + 3 * clearings.noise2((x & ~3) / 60f, (z & ~3) / 60f));
        if ((hash >>> 16) % 100 >= p.density * cover) return;
        treeSize[i] = (p.tall || variant == RealisticBiomeBase.redwoodSnow ? 12 : p.pine ? 8 : 6)
            + ((int) (hash >>> 8) & 3);
        owner[i] = i;
        int radius = 2 / stride;
        for (int a = -radius; a <= radius; a++) {
            for (int b = -radius; b <= radius; b++) {
                if ((a * a + b * b) * stride * stride > 5) continue;
                int u = i / width + a, v = i % width + b;
                if (u < 0 || u >= width || v < 0 || v >= width) continue;
                int j = u * width + v;
                if (owner[j] == -1) owner[j] = i;
            }
        }
    }

    static long treeHash(long seed, int x, int z) {
        long n = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xD1B54A32D192ED03L);
        n = (n ^ (n >>> 30)) * 0xBF58476D1CE4E5B9L;
        n = (n ^ (n >>> 27)) * 0x94D049BB133111EBL;
        return n ^ (n >>> 31);
    }
}
