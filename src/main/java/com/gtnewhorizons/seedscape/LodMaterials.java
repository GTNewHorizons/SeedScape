package com.gtnewhorizons.seedscape;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.BiomeDictionary;
import net.minecraftforge.common.BiomeDictionary.Type;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBiomeWrapper;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;

import rwg2.api.RWGBiomes;
import rwg2.biomes.realistic.RealisticBiomeBase;
import rwg2.biomes.realistic.land.RealisticBiomeMountainChain;
import rwg2.util.NoiseGenerator;

final class LodMaterials {

    private final IDhApiLevelWrapper level;
    private final IDhApiBlockStateWrapper water, air, ice, log, pineLog, leaves, needles;
    static final int STONE = 0, GRASS = 1, SAND = 2, SNOW = 3, GRAVEL = 4, RED_SAND = 5, CLAY = 6;
    private final IDhApiBlockStateWrapper[] ground;

    LodMaterials(IDhApiLevelWrapper level) throws IOException {
        this.level = level;
        ground = new IDhApiBlockStateWrapper[] { block("stone"), block("grass"), block("sand"), block("snow"),
            block("gravel"), block("sand:1"), block("hardened_clay") };
        water = block("water");
        ice = block("ice");
        log = block("log");
        pineLog = block("log:1");
        leaves = block("leaves");
        needles = block("leaves:1");
        air = DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper();
    }

    private IDhApiBlockStateWrapper block(String name) throws IOException {
        IDhApiBlockStateWrapper block = DhApi.Delayed.wrapperFactory
            .getDefaultBlockStateWrapper("minecraft:" + name, level);
        if (block == null || block.isAir()) throw new IOException("Missing LOD material: " + name);
        return block;
    }

    private static float stoneMix(RealisticBiomeBase v) {
        if (v instanceof RealisticBiomeMountainChain || v == RealisticBiomeBase.stoneMountainsCactus) return 0.20f;
        if (v == RealisticBiomeBase.darkRedwood || v == RealisticBiomeBase.darkRedwoodPlains) return 0.15f;
        if (v == RealisticBiomeBase.stoneMountains) return 0.08f;
        return -1;
    }

    final class Palette {

        final IDhApiBiomeWrapper biome;
        final boolean snowy, sandy, mesa, pine, tall;
        final int density;
        final List<List<DhApiTerrainDataPoint>> columns = new ArrayList<>(
            Collections.nCopies(257 * ground.length, null));

        Palette(BiomeGenBase base) {
            biome = DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[] { base }, level);
            EnumSet<Type> types = EnumSet.noneOf(Type.class);
            if (BiomeDictionary.isBiomeRegistered(base))
                Collections.addAll(types, BiomeDictionary.getTypesForBiome(base));
            snowy = types.contains(Type.SNOWY);
            sandy = types.contains(Type.SANDY);
            mesa = types.contains(Type.MESA);
            pine = snowy || types.contains(Type.CONIFEROUS);
            tall = base == RWGBiomes.baseRedwood || types.contains(Type.JUNGLE);
            if (types.contains(Type.OCEAN) || types.contains(Type.RIVER) || sandy || mesa) density = 0;
            else if (tall || types.contains(Type.DENSE)) density = 48;
            else if (types.contains(Type.FOREST) || base == RWGBiomes.baseHotForest
                || base == RWGBiomes.baseTemperateForest) density = 31;
            else if (types.contains(Type.SAVANNA) || types.contains(Type.PLAINS)) density = 3;
            else density = 0;
        }

        int surface(RealisticBiomeBase variant, int h, float slope, NoiseGenerator noise, int x, int z) {
            if (h < 63) return snowy || slope > 1.5f ? GRAVEL : SAND;
            if (mesa || variant == RealisticBiomeBase.mesa
                || variant == RealisticBiomeBase.canyon
                || variant == RealisticBiomeBase.redDesertMountains) return slope > 1.2f ? CLAY : RED_SAND;
            if (slope > 1.5f) return STONE;
            float mix = stoneMix(variant);
            boolean mountainSnow = variant == RealisticBiomeBase.woodmountains
                || variant == RealisticBiomeBase.redwoodSnow
                || variant == RealisticBiomeBase.snowHills
                || variant == RealisticBiomeBase.snowRivers
                || variant == RealisticBiomeBase.snowLakes
                || variant == RealisticBiomeBase.taigaHills;
            if (mix >= 0 || mountainSnow
                || variant == RealisticBiomeBase.woodhills
                || (variant == RealisticBiomeBase.jungleHills && slope > 1)
                || (variant == RealisticBiomeBase.redwood && slope > 0.2f)
                || (variant == RealisticBiomeBase.savannaForest && slope > 0.6f)) {
                int y = h - 1;
                float minSlope = mountainSnow ? 0.2f : 0;
                if (slope > minSlope || (mountainSnow && y > 108)) {
                    float variation = noise.noise3(x / 8f, z / 8f, y / 8f) * 0.5f;
                    if (mountainSnow && y > 110 + variation * 4 && slope < 0.3f + (y - 100) / 50f + variation)
                        return SNOW;
                    if (slope > minSlope && slope > 1.5f - (y - 60) / 65f + variation) return STONE;
                }
                if (mix >= 0 && noise.noise2(x / 12f, z / 12f) > mix) return STONE;
            }
            if (snowy) return GRASS;
            if (sandy || h <= 65) return SAND;
            return GRASS;
        }

        List<DhApiTerrainDataPoint> at(int height, int soil) {
            int key = soil * 257 + height;
            List<DhApiTerrainDataPoint> points = columns.get(key);
            if (points == null) {
                points = new ArrayList<>(5);
                add(points, Math.max(height, 63), 256, air, 15);
                if (height < 63) {
                    if (snowy) add(points, 62, 63, ice, 15);
                    add(points, height, snowy ? 62 : 63, water, 15);
                }
                addGround(points, height, soil);
                columns.set(key, points);
            }
            return points;
        }

        List<DhApiTerrainDataPoint> treeColumn(int h, int soil, int root, int size, int distance, Palette forest,
            boolean cap) {
            List<DhApiTerrainDataPoint> points = new ArrayList<>(7);
            int tip = root + size - (distance == 0 ? 0 : forest.pine ? (distance <= 2 ? 1 : 3) : 1);
            int bottom = Math.max(h, Math.min(tip - 1, root + size / 2));
            add(points, tip + (cap ? 1 : 0), 256, air, 15);
            if (cap) add(points, tip, tip + 1, ground[SNOW], 15);
            add(points, bottom, tip, forest.pine ? needles : leaves, 15);
            add(points, h, bottom, distance == 0 ? (forest.pine ? pineLog : log) : air, 10);
            addGround(points, h, soil);
            return points;
        }

        void addGround(List<DhApiTerrainDataPoint> points, int h, int soil) {
            add(points, h - 1, h, ground[snowy && soil == GRASS ? SNOW : soil], 15);
            add(points, 0, h - 1, ground[STONE], 0);
        }

        void add(List<DhApiTerrainDataPoint> points, int bottom, int top, IDhApiBlockStateWrapper block, int light) {
            if (bottom < top) points.add(DhApiTerrainDataPoint.create((byte) 0, 0, light, bottom, top, block, biome));
        }
    }
}
