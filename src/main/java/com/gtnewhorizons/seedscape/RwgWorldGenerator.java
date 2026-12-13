package com.gtnewhorizons.seedscape;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGeneratorReturnType;
import com.seibel.distanthorizons.api.interfaces.override.worldGenerator.IDhApiWorldGenerator;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;

final class RwgWorldGenerator implements IDhApiWorldGenerator {

    private final ArrayBlockingQueue<RwgTerrainSampler> workers;
    private final long[] counts = new long[3];
    private final Set<Long> recentSections = new HashSet<>();
    private int repeats;
    private long start, sampling, writing, queueWait, workerWait, idle, idleSince;
    private int outstanding;

    RwgWorldGenerator(IDhApiLevelWrapper level, long seed, boolean continents, int count) throws IOException {
        LodMaterials materials = new LodMaterials(level);
        workers = new ArrayBlockingQueue<>(count);
        for (int i = 0; i < count; i++) workers.add(new RwgTerrainSampler(seed, continents, materials, this));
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
    public CompletableFuture<Void> generateLod(int cx, int cz, int sx, int sz, byte detail, IDhApiFullDataSource data,
        EDhApiDistantGeneratorMode mode, ExecutorService pool, Consumer<IDhApiFullDataSource> done) {
        long submitted = onSubmit();
        try {
            CompletableFuture<Void> task = CompletableFuture.runAsync(() -> {
                long running = System.nanoTime();
                try {
                    if (detail < 0 || detail > getLargestDataDetailLevel())
                        throw new IllegalArgumentException("Invalid detail");
                    RwgTerrainSampler worker = workers.take();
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
            SeedScape.LOG.info("[SeedScape] First section requested");
        }
        if (outstanding++ == 0 && idleSince != 0) idle += now - idleSince;
        return now;
    }

    private synchronized void finished() {
        if (--outstanding == 0) idleSince = System.nanoTime();
    }

    synchronized void recordBatch(int cx, int cz, byte detail, int side, long submitted, long running, long begin,
        long noiseTime) {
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
            SeedScape.LOG.info(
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
