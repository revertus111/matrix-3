package com.rs.game.player.content;

import com.rs.game.player.Player;
import com.rs.game.player.controllers.Wilderness;

/**
 * Authoritative item-retention policy for player death.
 *
 * The normal/main game keeps inventory and equipment. Future game modes such as
 * Hardcore can branch here once their player-mode state exists, without
 * duplicating death-item rules across controllers.
 */
public final class DeathPolicy {

    private DeathPolicy() {
    }

    public static boolean keepsInventoryAndEquipment(Player player) {
        return true;
    }
    /**
     * Opt-in ordinary-world beta shortcut. Controller-owned, PvP, dynamic and
     * unsafe deaths retain their existing path, including future retention rules.
     */
    public static boolean canUseBetaSafeHub(Player player) {
        return Boolean.getBoolean("slopscape.beta.safeHubRespawn")
                && player != null && player.isDead() && !player.hasFinished()
                && player.getControlerManager().getControler() == null
                && !player.isCanPvp() && !player.isAtDynamicRegion()
                && !Wilderness.isAtWild(player) && keepsInventoryAndEquipment(player);
    }
}
