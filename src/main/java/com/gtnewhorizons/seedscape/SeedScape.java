package com.gtnewhorizons.seedscape;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.BiomeDictionary;
import net.minecraftforge.common.BiomeDictionary.Type;
import net.minecraftforge.common.DimensionManager;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGeneratorReturnType;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBiomeWrapper;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.interfaces.override.worldGenerator.IDhApiWorldGenerator;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelLoadEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.config.types.ConfigEntry;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import rwg2.RWG;
import rwg2.api.RWGBiomes;
import rwg2.biomes.realistic.RealisticBiomeBase;
import rwg2.util.PerlinNoise;
import rwg2.world.ChunkGeneratorRealistic;
import rwg2.world.ChunkManagerRealistic;

@Mod(
    modid = "seedscape",
    name = "SeedScape",
    version = Tags.VERSION,
    acceptableRemoteVersions = "*",
    dependencies = "required-after:rwg2;required-after:distanthorizons")
public final class SeedScape {

    private static final Logger LOG = LogManager.getLogger("seedscape");
    private static volatile WeakReference<WorldServer> registered = new WeakReference<>(null);

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (!event.getSide()
            .isClient()) return;
        DhApiResult<Void> binding = DhApiEventRegister.on(DhApiLevelLoadEvent.class, new Load());
        if (!binding.success) LOG.warn("[SeedScape] " + binding.message);
        else FMLCommonHandler.instance()
            .bus()
            .register(new Client());
    }

    public static final class Client {

        private boolean active;

        @SubscribeEvent
        public void tick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            World world = Minecraft.getMinecraft().theWorld;
            WorldServer server = registered.get();
            boolean inOverworld = server != null && world != null
                && world.provider.dimensionId == 0
                && server == DimensionManager.getWorld(0);
            if (active == inOverworld) return;
            active = inOverworld;
            try {
                updateRadius(Config.Common.WorldGenerator.surfaceRegenMaxDistancePercent, active);
            } catch (LinkageError | RuntimeException e) {
                LOG.warn("[SeedScape] Cannot adjust refinement distance", e);
            }
        }
    }

    static void updateRadius(ConfigEntry<Double> setting, boolean active) {
        if (!active) {
            if ("seedscape".equals(setting.getApiUser()) && setting.getApiValue() != null) {
                setting.setApiValue(null, "seedscape");
                LOG.info("[SeedScape] Restored refinement distance");
            }
            return;
        }
        double current = setting.get();
        if (setting.getApiValue() == null && setting.getAllowApiOverride()
            && !setting.mcVersionOverridePresent()
            && (current < 0 || current > 0.125)) {
            setting.setApiValue(0.125, "seedscape");
        }
        LOG.info("[SeedScape] Refinement distance fraction=" + setting.get());
    }

    public static final class Load extends DhApiLevelLoadEvent {

        @Override
        public void onLevelLoad(DhApiEventParam<EventParam> event) {
            IDhApiLevelWrapper level = event.value.levelWrapper;
            WorldServer world = DimensionManager.getWorld(0);
            if (world == null || level.getWrappedMcObject() != world) return;
            WorldType type = world.getWorldInfo()
                .getTerrainType();
            if (type != RWG.worldtype && type != RWG.continentWorldtype) return;
            if (!(world.getWorldChunkManager() instanceof ChunkManagerRealistic)) return;
            try {
                int threads = DhApi.Delayed.configs.multiThreading()
                    .threadCount()
                    .getValue();
                int count = Math.max(1, Math.min(8, threads));
                Generator gen = new Generator(level, world.getSeed(), type == RWG.continentWorldtype, count);
                DhApiResult<Void> result = DhApi.worldGenOverrides.registerWorldGeneratorOverride(level, gen);
                if (result.success) {
                    registered = new WeakReference<>(world);
                    LOG.info("[SeedScape] Registered " + Tags.VERSION + ", workers=" + count);
                } else LOG.warn("[SeedScape] " + result.message);
            } catch (IOException | RuntimeException | LinkageError e) {
                LOG.warn("[SeedScape] Registration failed", e);
            }
        }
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

    static final class Generator implements IDhApiWorldGenerator {

        private final IDhApiLevelWrapper level;
        private final ArrayBlockingQueue<Worker> workers;
        private final long seed;
        private final IDhApiBlockStateWrapper water, air, ice, log, pineLog, leaves, needles;
        static final int STONE = 0, GRASS = 1, SAND = 2, SNOW = 3, GRAVEL = 4, RED_SAND = 5, CLAY = 6;
        private final IDhApiBlockStateWrapper[] ground;
        private final long[] counts = new long[3];
        private final Set<Long> recentSections = new HashSet<>();
        private int repeats;
        private long start, sampling, writing, queueWait, workerWait, idle, idleSince;
        private int outstanding;

        Generator(IDhApiLevelWrapper level, long seed, boolean continents, int count) throws IOException {
            this.level = level;
            this.seed = seed;
            ground = new IDhApiBlockStateWrapper[] { block("stone"), block("grass"), block("sand"), block("snow"),
                block("gravel"), block("sand:1"), block("hardened_clay") };
            water = block("water");
            ice = block("ice");
            log = block("log");
            pineLog = block("log:1");
            leaves = block("leaves");
            needles = block("leaves:1");
            air = DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper();
            workers = new ArrayBlockingQueue<>(count);
            for (int i = 0; i < count; i++) workers.add(new Worker(seed, continents));
        }

        private IDhApiBlockStateWrapper block(String name) throws IOException {
            IDhApiBlockStateWrapper block = DhApi.Delayed.wrapperFactory
                .getDefaultBlockStateWrapper("minecraft:" + name, level);
            if (block == null || block.isAir()) throw new IOException("Missing LOD material: " + name);
            return block;
        }

        @Override
        public EDhApiWorldGeneratorReturnType getReturnType() {
            return EDhApiWorldGeneratorReturnType.API_DATA_SOURCES;
        }

        @Override
        public byte getLargestDataDetailLevel() {
            return 2;
        }

        @Override
        public CompletableFuture<Void> generateLod(int cx, int cz, int sx, int sz, byte detail,
            IDhApiFullDataSource data, EDhApiDistantGeneratorMode mode, ExecutorService pool,
            Consumer<IDhApiFullDataSource> done) {
            long submitted = onSubmit();
            try {
                CompletableFuture<Void> task = CompletableFuture.runAsync(() -> {
                    long running = System.nanoTime();
                    try {
                        if (detail < 0 || detail > getLargestDataDetailLevel())
                            throw new IllegalArgumentException("Invalid detail");
                        Worker worker = workers.take();
                        try {
                            worker.fill(cx, cz, detail, data, submitted, running);
                        } finally {
                            workers.add(worker);
                        }
                        done.accept(data);
                    } catch (InterruptedException e) {
                        Thread.currentThread()
                            .interrupt();
                        throw new CancellationException();
                    }
                }, pool);
                task.whenComplete((result, error) -> finished());
                return task;
            } catch (RuntimeException e) {
                finished();
                throw e;
            }
        }

        private synchronized long onSubmit() {
            long now = System.nanoTime();
            if (start == 0) {
                start = now;
                LOG.info("[SeedScape] First section requested");
            }
            if (outstanding++ == 0 && idleSince != 0) idle += now - idleSince;
            return now;
        }

        private synchronized void finished() {
            if (--outstanding == 0) idleSince = System.nanoTime();
        }

        private final class Worker {

            final ChunkManagerRealistic manager;
            final ChunkGeneratorRealistic terrain;
            final RealisticBiomeBase[] biomes = new RealisticBiomeBase[256];
            final Map<BiomeGenBase, Palette> palettes = new IdentityHashMap<>();
            final PerlinNoise clearings;
            int[] elevation, soil, treeSize, owner;
            Palette[] colors;

            Worker(long seed, boolean continents) {
                manager = new ChunkManagerRealistic(seed, continents);
                terrain = new ChunkGeneratorRealistic(manager, seed, continents);
                clearings = new PerlinNoise(seed);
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
                    treeSize = new int[width * width];
                    owner = new int[width * width];
                    colors = new Palette[width * width];
                }
                Arrays.fill(owner, -1);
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
                                elevation[i] = top(heights[index(x, z)]);
                                soil[i] = p.surface(variant, elevation[i], slope(heights, x, z, stride));
                                if (p.density > 0 && (soil[i] == GRASS || soil[i] == SNOW)) {
                                    plant(i, origin(cx, dx + x), origin(cz, dz + z), width, stride, variant);
                                }
                            }
                        }
                    }
                }
                for (int i = 0; i < owner.length; i++) {
                    int root = owner[i];
                    List<DhApiTerrainDataPoint> points;
                    if (root >= 0 && elevation[i] >= 63 && elevation[i] < elevation[root] + treeSize[root] - 3) {
                        int x = (i / width - root / width) * stride;
                        int z = (i % width - root % width) * stride;
                        int distance = x * x + z * z;
                        boolean cap = colors[root].snowy && ((distance == 0 && stride == 1)
                            || (treeHash(seed, origin(cx, i / width * stride), origin(cz, i % width * stride)) & 3)
                                == 0);
                        points = colors[i].treeColumn(
                            elevation[i],
                            soil[i],
                            elevation[root],
                            treeSize[root],
                            distance,
                            colors[root],
                            cap);
                    } else {
                        points = colors[i].at(elevation[i], soil[i]);
                    }
                    data.setApiDataPointColumn(i / width, i % width, EDhApiWorldGenerationStep.SURFACE, points);
                }
                recordBatch(cx, cz, detail, blocks / 16, submitted, running, begin, noiseTime);
            }

            private Palette palette(RealisticBiomeBase biome) {
                Palette p = palettes.get(biome.baseBiome);
                if (p == null) {
                    p = new Palette(biome.baseBiome);
                    palettes.put(biome.baseBiome, p);
                }
                return p;
            }

            private void plant(int i, int x, int z, int width, int stride, RealisticBiomeBase variant) {
                long hash = treeHash(seed, x & ~3, z & ~3);
                int mask = 4 - stride;
                if ((x & 3) != ((int) hash & mask) || (z & 3) != ((int) (hash >>> 2) & mask)) return;
                int h = elevation[i];
                if (h < 66 || h > 235 || (variant == RealisticBiomeBase.snowHills && h > 110)) return;
                Palette p = colors[i];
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
        }

        static long treeHash(long seed, int x, int z) {
            long n = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xD1B54A32D192ED03L);
            n = (n ^ (n >>> 30)) * 0xBF58476D1CE4E5B9L;
            n = (n ^ (n >>> 27)) * 0x94D049BB133111EBL;
            return n ^ (n >>> 31);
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

            int surface(RealisticBiomeBase variant, int h, float slope) {
                if (h < 63) return snowy || slope > 1.5f ? GRAVEL : SAND;
                if (mesa || variant == RealisticBiomeBase.mesa
                    || variant == RealisticBiomeBase.canyon
                    || variant == RealisticBiomeBase.redDesertMountains) return slope > 1.2f ? CLAY : RED_SAND;
                if (slope > 1.5f) return STONE;
                if (snowy) return SNOW;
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
                add(points, h - 1, h, ground[soil], 15);
                add(points, 0, h - 1, ground[STONE], 0);
            }

            void add(List<DhApiTerrainDataPoint> points, int bottom, int top, IDhApiBlockStateWrapper block,
                int light) {
                if (bottom < top)
                    points.add(DhApiTerrainDataPoint.create((byte) 0, 0, light, bottom, top, block, biome));
            }
        }

        private synchronized void recordBatch(int cx, int cz, byte detail, int side, long submitted, long running,
            long begin, long noiseTime) {
            long now = System.nanoTime();
            queueWait += running - submitted;
            workerWait += begin - running;
            counts[detail] += (long) side * side;
            long key = ((long) cx << 32) | ((cz & 0x3fffffffL) << 2) | detail;
            if (!recentSections.add(key)) repeats++;
            sampling += noiseTime;
            writing += now - begin - noiseTime;
            if (now - start >= 10_000_000_000L) {
                long total = counts[0] + counts[1] + counts[2];
                int sections = recentSections.size() + repeats;
                LOG.info(
                    "[SeedScape] chunks/s=" + Math.round(total * 1e9 / (now - start))
                        + " chunks by stride 1/2/4="
                        + counts[0]
                        + "/"
                        + counts[1]
                        + "/"
                        + counts[2]
                        + " repeated sections="
                        + repeats
                        + "/"
                        + sections
                        + " worker us/chunk RWG="
                        + sampling / total / 1000
                        + " DH="
                        + writing / total / 1000
                        + " wait us/section pool="
                        + queueWait / sections / 1000
                        + " worker="
                        + workerWait / sections / 1000
                        + " idle="
                        + Math.round(100.0 * idle / (now - start))
                        + "%"
                        + " avgWorkers="
                        + Math.round(100.0 * (sampling + writing) / (now - start)) / 100.0);
                start = now;
                sampling = writing = queueWait = workerWait = idle = 0;
                Arrays.fill(counts, 0);
                repeats = 0;
                recentSections.clear();
            }
        }

        @Override
        public void preGeneratorTaskStart() {}

        @Override
        public void close() {}
    }
}
