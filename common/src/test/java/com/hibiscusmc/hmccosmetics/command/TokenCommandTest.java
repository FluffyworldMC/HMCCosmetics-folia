package com.hibiscusmc.hmccosmetics.command;

import com.hibiscusmc.hmccosmetics.HMCCosmeticsPlugin;
import com.hibiscusmc.hmccosmetics.cosmetic.Cosmetic;
import com.hibiscusmc.hmccosmetics.cosmetic.Cosmetics;
import com.hibiscusmc.hmccosmetics.token.CosmeticTokens;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class TokenCommandTest {
    @BeforeAll
    static void initializeCosmetic() throws ClassNotFoundException {
        try (var ignored = mockConstruction(ItemStack.class)) {
            Class.forName("com.hibiscusmc.hmccosmetics.cosmetic.Cosmetic");
        }
    }

    @Test
    void forwardsTheNewAndLegacyCommandArguments() {
        var handler = new CosmeticCommand();
        var sender = mock(CommandSender.class);
        var command = mock(Command.class);
        var plugin = mock(HMCCosmeticsPlugin.class);
        var service = mock(CosmeticTokens.class);
        when(sender.hasPermission(CosmeticCommand.GIVE_TOKEN_PERMISSION)).thenReturn(true);
        when(plugin.getCosmeticTokens()).thenReturn(service);

        try (var plugins = mockStatic(HMCCosmeticsPlugin.class)) {
            plugins.when(HMCCosmeticsPlugin::getInstance).thenReturn(plugin);
            assertTrue(handler.onCommand(sender, command, "cosmetics",
                    new String[]{"token", "give", "buckeye_wings", "PlayerName", "1"}));
            assertTrue(handler.onCommand(sender, command, "cosmetics",
                    new String[]{"givetoken", "buckeye_wings", "PlayerName"}));
            verify(service).give(sender, new String[]{"buckeye_wings", "PlayerName", "1"}, false);
            verify(service).give(sender, new String[]{"buckeye_wings", "PlayerName"}, false);
        }
    }

    @Test
    void completesEveryTokenArgumentAndChecksPermission() {
        var completer = new CosmeticCommandTabComplete();
        var sender = mock(CommandSender.class);
        var command = mock(Command.class);
        var target = mock(Player.class);
        var unlockable = mock(Cosmetic.class);
        var free = mock(Cosmetic.class);
        when(sender.hasPermission(CosmeticCommand.GIVE_TOKEN_PERMISSION)).thenReturn(true);
        when(target.getName()).thenReturn("PlayerName");
        when(unlockable.getId()).thenReturn("buckeye_wings");
        when(unlockable.requiresPermission()).thenReturn(true);

        try (var bukkit = mockStatic(Bukkit.class); var cosmetics = mockStatic(Cosmetics.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(target));
            cosmetics.when(Cosmetics::values).thenReturn(Set.of(unlockable, free));

            assertEquals(List.of("token"), completer.onTabComplete(sender, command, "cosmetics", new String[]{"to"}));
            assertEquals(List.of("give"), completer.onTabComplete(sender, command, "cosmetics", new String[]{"token", "gi"}));
            assertEquals(List.of("buckeye_wings"), completer.onTabComplete(sender, command, "cosmetics",
                    new String[]{"token", "give", ""}));
            assertEquals(List.of("PlayerName"), completer.onTabComplete(sender, command, "cosmetics",
                    new String[]{"token", "give", "buckeye_wings", "Pla"}));
            assertEquals(List.of("1", "16", "64"), completer.onTabComplete(sender, command, "cosmetics",
                    new String[]{"token", "give", "buckeye_wings", "PlayerName", ""}));
            assertEquals(List.of(), completer.onTabComplete(sender, command, "cosmetics", new String[]{"token", "invalid", ""}));
            when(sender.hasPermission(CosmeticCommand.GIVE_TOKEN_PERMISSION)).thenReturn(false);
            assertEquals(List.of(), completer.onTabComplete(sender, command, "cosmetics", new String[]{"token", ""}));
        }
    }
}
