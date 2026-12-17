package com.gtnewhorizons.seedscape;

import java.util.Arrays;

import com.gtnewhorizons.seedscape.LodMaterials.Palette;

import rwg2.biomes.realistic.RealisticBiomeBase;
import rwg2.biomes.realistic.land.RealisticBiomeMountainChain;
import rwg2.util.PerlinNoise;

final class VegetationGenerator {

    private final long seed;
    private final PerlinNoise clearings;
    int[] treeSize, owner;
    private int[] candidates;
    private float[] heights, requiredStrength, strengths;
    private int count, side, regions;

    VegetationGenerator(long seed) {
        this.seed = seed;
        clearings = new PerlinNoise(seed);
    }

    void reset(int width, int blocks) {
        int size = width * width;
        count = 0;
        side = blocks / 4;
        regions = blocks / 16 + 1;
        if (heights == null || heights.length != side * side) {
            heights = new float[side * side];
            candidates = new int[heights.length];
            requiredStrength = new float[heights.length];
            strengths = new float[regions * regions];
        }
        Arrays.fill(strengths, -1);
        if (owner == null || owner.length != size) {
            treeSize = new int[size];
            owner = new int[size];
        }
        Arrays.fill(owner, -1);
    }

    void sample(int x, int z, float height) {
        heights[x / 4 * side + z / 4] = height;
    }

    void consider(int i, int x, int z, int stride, RealisticBiomeBase variant, int h, Palette p) {
        long hash = treeHash(seed, x & ~3, z & ~3);
        int mask = 4 - stride;
        if ((x & 3) != ((int) hash & mask) || (z & 3) != ((int) (hash >>> 2) & mask)) return;
        if (h < 66 || h > 235) return;
        float cover = Math.max(0, 1 + 3 * clearings.noise2((x & ~3) / 60f, (z & ~3) / 60f));
        float chance = p.density * cover * treeCover(variant, h);
        int roll = (int) ((hash >>> 16) % 100);
        if (roll >= chance) return;
        candidates[count] = i;
        requiredStrength[count++] = variant instanceof RealisticBiomeMountainChain ? roll / chance : -1;
        boolean tall = (p.tall || variant == RealisticBiomeBase.redwoodSnow) && (h < 110 || !isRedwood(variant));
        treeSize[i] = (tall ? 12 : p.pine ? 8 : 6) + ((int) (hash >>> 8) & 3);
    }

    private static boolean isRedwood(RealisticBiomeBase v) {
        return v == RealisticBiomeBase.redwood || v == RealisticBiomeBase.redwoodSnow
            || v == RealisticBiomeBase.darkRedwood
            || v == RealisticBiomeBase.darkRedwoodPlains;
    }

    static float treeCover(RealisticBiomeBase v, int h) {
        if (v == RealisticBiomeBase.duneValleyForest && h >= 82) return 0;
        if (h < 100) return 1;
        if (v == RealisticBiomeBase.jungleHills) return 1f / 3;
        if (v == RealisticBiomeBase.savannaDunes || v == RealisticBiomeBase.stoneMountains
            || v == RealisticBiomeBase.stoneMountainsCactus) return h < 120 ? 0.1f : 0;
        if (h >= 110 && (v == RealisticBiomeBase.snowHills || v == RealisticBiomeBase.snowRivers)) return 0;
        if (h >= 120 && (isRedwood(v) || v == RealisticBiomeBase.woodhills
            || v == RealisticBiomeBase.woodmountains
            || v == RealisticBiomeBase.snowLakes
            || v == RealisticBiomeBase.taigaHills)) return 0;
        return 1;
    }

    void plant(int width, int stride) {
        for (int n = 0; n < count; n++) {
            int i = candidates[n];
            if (requiredStrength[n] >= 0 && requiredStrength[n] >= strength(i / width * stride, i % width * stride))
                continue;
            plantTree(i, width, stride);
        }
    }

    private float strength(int x, int z) {
        // RWG2 offsets decoration by eight blocks, so a region can span four terrain chunks.
        int rx = (x + 8) / 16, rz = (z + 8) / 16;
        int key = rx * regions + rz;
        if (strengths[key] < 0) strengths[key] = gentleFraction(heights, side, rx * 4 - 2, rz * 4 - 2);
        return strengths[key];
    }

    static float gentleFraction(float[] heights, int side, int startX, int startZ) {
        int gentle = 0, total = 0;
        for (int x = Math.max(0, startX); x < Math.min(side, startX + 4); x++) {
            for (int z = Math.max(0, startZ); z < Math.min(side, startZ + 4); z++) {
                int i = x * side + z;
                float h = heights[i];
                total++;
                if (x > 0 && Math.abs(h - heights[i - side]) > 4) continue;
                if (x + 1 < side && Math.abs(h - heights[i + side]) > 4) continue;
                if (z > 0 && Math.abs(h - heights[i - 1]) > 4) continue;
                if (z + 1 < side && Math.abs(h - heights[i + 1]) > 4) continue;
                gentle++;
            }
        }
        return (float) gentle / total;
    }

    private void plantTree(int i, int width, int stride) {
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
