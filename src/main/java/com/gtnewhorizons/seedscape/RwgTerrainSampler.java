package com.gtnewhorizons.seedscape;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

import net.minecraft.world.biome.BiomeGenBase;

import com.gtnewhorizons.seedscape.LodMaterials.Palette;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;

import rwg2.biomes.realistic.RealisticBiomeBase;
import rwg2.util.NoiseGenerator;
import rwg2.util.NoiseSelector;
import rwg2.world.ChunkGeneratorRealistic;
import rwg2.world.ChunkManagerRealistic;

final class RwgTerrainSampler {

    private final long seed;
    private final VegetationGenerator vegetation;
    private final NoiseGenerator surfaceNoise;
    private final LodMaterials materials;
    private final RwgWorldGenerator generator;
    private final ChunkManagerRealistic manager;
    private final ChunkGeneratorRealistic terrain;
    private final RealisticBiomeBase[] biomes = new RealisticBiomeBase[256];
    private final Map<BiomeGenBase, Palette> palettes = new IdentityHashMap<>();
    private int[] elevation, soil;
    private Palette[] colors;

    RwgTerrainSampler(long seed, boolean continents, LodMaterials materials, RwgWorldGenerator generator) {
        this.seed = seed;
        this.materials = materials;
        this.generator = generator;
        manager = new ChunkManagerRealistic(seed, continents);
        terrain = new ChunkGeneratorRealistic(manager, seed, continents);
        vegetation = new VegetationGenerator(seed);
        surfaceNoise = NoiseSelector.createNoiseGenerator(seed);
    }

    void fill(int cx, int cz, byte detail, IDhApiFullDataSource data, long submitted, long running) {
        int stride = 1 << detail;
        int width = data.getWidthInDataColumns();
        int blocks = width * stride;
        if (blocks <= 0 || blocks % 16 != 0) throw new IllegalArgumentException("Unexpected DH grid");
        long begin = System.nanoTime();
        long noiseTime = 0;
        if (colors == null || colors.length != width * width) {
            elevation = new int[width * width];
            soil = new int[width * width];
            colors = new Palette[width * width];
        }
        vegetation.reset(width, blocks);
        for (int dx = 0; dx < blocks; dx += 16) {
            for (int dz = 0; dz < blocks; dz += 16) {
                if (Thread.currentThread()
                    .isInterrupted()) throw new CancellationException();
                long before = System.nanoTime();
                float[] heights = terrain.getNewNoise(manager, origin(cx, dx), origin(cz, dz), biomes, stride);
                noiseTime += System.nanoTime() - before;
                for (int x = 0; x < 16; x += stride) {
                    for (int z = 0; z < 16; z += stride) {
                        int i = ((dx + x) >> detail) * width + ((dz + z) >> detail);
                        RealisticBiomeBase variant = biomes[index(z, x)];
                        Palette p = palette(variant);
                        colors[i] = p;
                        float height = heights[index(x, z)];
                        if ((x | z) % 4 == 0) vegetation.sample(dx + x, dz + z, height);
                        elevation[i] = top(height);
                        int worldX = origin(cx, dx + x), worldZ = origin(cz, dz + z);
                        soil[i] = p
                            .surface(variant, elevation[i], slope(heights, x, z, stride), surfaceNoise, worldX, worldZ);
                        if (p.density > 0 && soil[i] == LodMaterials.GRASS) {
                            vegetation.consider(i, worldX, worldZ, stride, variant, elevation[i], p);
                        }
                    }
                }
            }
        }
        vegetation.plant(width, stride);
        int[] owner = vegetation.owner;
        int[] treeSize = vegetation.treeSize;
        for (int i = 0; i < owner.length; i++) {
            int root = owner[i];
            List<DhApiTerrainDataPoint> points;
            if (root >= 0 && elevation[i] >= 63 && elevation[i] < elevation[root] + treeSize[root] - 3) {
                int x = (i / width - root / width) * stride;
                int z = (i % width - root % width) * stride;
                int distance = x * x + z * z;
                boolean cap = colors[root].snowy && ((distance == 0 && stride == 1) || (VegetationGenerator
                    .treeHash(seed, origin(cx, i / width * stride), origin(cz, i % width * stride)) & 3) == 0);
                points = colors[i]
                    .treeColumn(elevation[i], soil[i], elevation[root], treeSize[root], distance, colors[root], cap);
            } else {
                points = colors[i].at(elevation[i], soil[i]);
            }
            data.setApiDataPointColumn(i / width, i % width, EDhApiWorldGenerationStep.SURFACE, points);
        }
        generator.recordBatch(cx, cz, detail, blocks / 16, submitted, running, begin, noiseTime);
    }

    private Palette palette(RealisticBiomeBase biome) {
        Palette p = palettes.get(biome.baseBiome);
        if (p == null) {
            p = materials.new Palette(biome.baseBiome);
            palettes.put(biome.baseBiome, p);
        }
        return p;
    }

    static int origin(int chunk, int offset) {
        return chunk * 16 + offset;
    }

    static int index(int x, int z) {
        return x * 16 + z;
    }

    static int top(float height) {
        return Math.max(0, Math.min(255, (int) height)) + 1;
    }

    static float slope(float[] heights, int x, int z, int stride) {
        int i = index(x, z);
        float h = heights[i], delta = 0;
        if (x >= stride) delta = Math.abs(h - heights[i - 16 * stride]);
        if (x + stride < 16) delta = Math.max(delta, Math.abs(h - heights[i + 16 * stride]));
        if (z >= stride) delta = Math.max(delta, Math.abs(h - heights[i - stride]));
        if (z + stride < 16) delta = Math.max(delta, Math.abs(h - heights[i + stride]));
        return delta / stride;
    }
}
