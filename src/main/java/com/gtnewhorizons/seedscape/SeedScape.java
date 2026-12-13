package com.gtnewhorizons.seedscape;

import java.io.IOException;
import java.lang.ref.WeakReference;

import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.DimensionManager;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelLoadEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import rwg2.RWG;
import rwg2.world.ChunkManagerRealistic;

@Mod(
    modid = "seedscape",
    name = "SeedScape",
    version = Tags.VERSION,
    acceptableRemoteVersions = "*",
    dependencies = "required-after:rwg2;required-after:distanthorizons")
public final class SeedScape {

    static final Logger LOG = LogManager.getLogger("seedscape");
    static volatile WeakReference<WorldServer> registered = new WeakReference<>(null);

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (!event.getSide()
            .isClient()) return;
        DhApiResult<Void> binding = DhApiEventRegister.on(DhApiLevelLoadEvent.class, new Load());
        if (!binding.success) LOG.warn("[SeedScape] " + binding.message);
        else FMLCommonHandler.instance()
            .bus()
            .register(new DetailController());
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
                RwgWorldGenerator gen = new RwgWorldGenerator(
                    level,
                    world.getSeed(),
                    type == RWG.continentWorldtype,
                    count);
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
}
