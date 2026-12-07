package io.github.chestds.companion;

import net.fabricmc.api.ClientModInitializer;

/** Starts the local connection ChestDS's second screen uses. */
public class CompanionMod implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        Server.start();
    }
}
