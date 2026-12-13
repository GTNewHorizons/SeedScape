package com.gtnewhorizons.seedscape;

import net.minecraft.client.Minecraft;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.config.types.ConfigEntry;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

public final class DetailController {

    private boolean active;

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        World world = Minecraft.getMinecraft().theWorld;
        WorldServer server = SeedScape.registered.get();
        boolean inOverworld = server != null && world != null
            && world.provider.dimensionId == 0
            && server == DimensionManager.getWorld(0);
        if (active == inOverworld) return;
        active = inOverworld;
        try {
            updateRadius(Config.Common.WorldGenerator.surfaceRegenMaxDistancePercent, active);
        } catch (LinkageError | RuntimeException e) {
            SeedScape.LOG.warn("[SeedScape] Cannot adjust refinement distance", e);
        }
    }

    private static void updateRadius(ConfigEntry<Double> setting, boolean active) {
        if (!active) {
            if ("seedscape".equals(setting.getApiUser()) && setting.getApiValue() != null) {
                setting.setApiValue(null, "seedscape");
                SeedScape.LOG.info("[SeedScape] Restored refinement distance");
            }
            return;
        }
        double current = setting.get();
        if (setting.getApiValue() == null && setting.getAllowApiOverride()
            && !setting.mcVersionOverridePresent()
            && (current < 0 || current > 0.125)) {
            setting.setApiValue(0.125, "seedscape");
        }
        SeedScape.LOG.info("[SeedScape] Refinement distance fraction=" + setting.get());
    }
}
