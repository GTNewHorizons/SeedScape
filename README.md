# SeedScape

SeedScape is a work in progress for Minecraft 1.7.10 Forge. It samples RWG2 terrain directly from the world seed and sends the results to Distant Horizons.

Tested in singleplayer with RWG2 2.1.3 and Distant Horizons 3.4.1. Use a new RWG2 world for testing. Distant Horizons caches the generated terrain.

Trees, snow, ice and surface blocks are approximations. The preview omits caves and structures. SeedScape limits the refinement pass to one eighth of the render distance while the RWG2 overworld is active.
