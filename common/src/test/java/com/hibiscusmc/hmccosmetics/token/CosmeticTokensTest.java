package com.hibiscusmc.hmccosmetics.token;

import com.hibiscusmc.hmccosmetics.HMCCosmeticsPlugin;
import com.hibiscusmc.hmccosmetics.cosmetic.Cosmetic;
import com.hibiscusmc.hmccosmetics.cosmetic.Cosmetics;
import com.hibiscusmc.hmccosmetics.util.MessagesUtil;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class CosmeticTokensTest {
    private static final String ID = "buckeye_wings";
    private static final String PERMISSION = "hmccosmetics.buckeye_wings";

    @TempDir
    Path directory;
    private final UUID playerId = UUID.randomUUID();
    private CosmeticTokens tokens;
    private Player player;
    private Cosmetic cosmetic;
    private PlayerInventory inventory;
    private ItemStack token;

    @BeforeAll
    static void initializeCosmetic() throws ClassNotFoundException {
        try (var ignored = mockConstruction(ItemStack.class)) {
            Class.forName("com.hibiscusmc.hmccosmetics.cosmetic.Cosmetic");
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        var plugin = mock(HMCCosmeticsPlugin.class);
        var server = mock(Server.class);
        var plugins = mock(PluginManager.class);
        when(plugin.namespace()).thenReturn("hmccosmetics");
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(plugins);
        when(plugins.isPluginEnabled("LuckPerms")).thenReturn(true);
        Files.writeString(directory.resolve("tokens.yml"), "enabled: true\n");
        tokens = new CosmeticTokens(plugin);
        tokens.reload();

        cosmetic = mock(Cosmetic.class);
        when(cosmetic.getId()).thenReturn(ID);
        when(cosmetic.getPermission()).thenReturn(PERMISSION);
        when(cosmetic.requiresPermission()).thenReturn(true);

        player = mock(Player.class);
        inventory = mock(PlayerInventory.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getInventory()).thenReturn(inventory);
        token = mock(ItemStack.class);
        var meta = mock(ItemMeta.class);
        var data = mock(PersistentDataContainer.class);
        when(token.hasItemMeta()).thenReturn(true);
        when(token.getItemMeta()).thenReturn(meta);
        when(token.getAmount()).thenReturn(1);
        when(token.asOne()).thenReturn(token);
        when(token.asQuantity(1)).thenReturn(token);
        when(token.getMaxStackSize()).thenReturn(64);
        when(meta.getPersistentDataContainer()).thenReturn(data);
        when(data.get(any(), eq(PersistentDataType.STRING))).thenReturn(ID);
        when(inventory.getItem(EquipmentSlot.HAND)).thenReturn(token);
        when(inventory.addItem(token)).thenReturn(new HashMap<>());
    }

    @Test
    void takesOneTokenAndRejectsAnotherClickDuringTheSave() {
        var save = new CompletableFuture<Boolean>();
        var remaining = mock(ItemStack.class);
        when(token.getAmount()).thenReturn(3);
        when(token.asQuantity(2)).thenReturn(remaining);

        try (var bukkit = mockStatic(Bukkit.class);
             var cosmetics = mockStatic(Cosmetics.class);
             var grants = mockStatic(LuckPermsTokenGrants.class);
             var messages = mockStatic(MessagesUtil.class)) {
            cosmetics.when(() -> Cosmetics.getCosmetic(ID)).thenReturn(cosmetic);
            grants.when(LuckPermsTokenGrants::isAvailable).thenReturn(true);
            grants.when(() -> LuckPermsTokenGrants.grant(playerId, PERMISSION)).thenReturn(save);

            click();
            click();
            save.complete(true);

            verify(inventory).setItem(EquipmentSlot.HAND, remaining);
            grants.verify(() -> LuckPermsTokenGrants.grant(playerId, PERMISSION));
            verify(inventory, never()).addItem(token);
        }
    }

    @Test
    void returnsTheTokenOnJoinIfTheSaveFailedWhileThePlayerWasAway() {
        var save = new CompletableFuture<Boolean>();
        try (var bukkit = mockStatic(Bukkit.class);
             var cosmetics = mockStatic(Cosmetics.class);
             var grants = mockStatic(LuckPermsTokenGrants.class);
             var messages = mockStatic(MessagesUtil.class)) {
            cosmetics.when(() -> Cosmetics.getCosmetic(ID)).thenReturn(cosmetic);
            grants.when(LuckPermsTokenGrants::isAvailable).thenReturn(true);
            grants.when(() -> LuckPermsTokenGrants.grant(playerId, PERMISSION)).thenReturn(save);

            click();
            save.complete(false);
            var join = mock(PlayerJoinEvent.class);
            when(join.getPlayer()).thenReturn(player);
            tokens.onJoin(join);
            tokens.onJoin(join);

            verify(inventory).setItem(EquipmentSlot.HAND, null);
            verify(inventory).addItem(token);
        }
    }

    @Test
    void leavesTokensInTheInventoryForAlreadyUnlockedCosmetics() {
        when(player.hasPermission(PERMISSION)).thenReturn(true);
        try (var cosmetics = mockStatic(Cosmetics.class);
             var grants = mockStatic(LuckPermsTokenGrants.class);
             var messages = mockStatic(MessagesUtil.class)) {
            cosmetics.when(() -> Cosmetics.getCosmetic(ID)).thenReturn(cosmetic);
            grants.when(LuckPermsTokenGrants::isAvailable).thenReturn(true);

            click();

            verifyNoInteractions(inventory);
            grants.verify(() -> LuckPermsTokenGrants.grant(playerId, PERMISSION), never());
        }
    }

    private void click() {
        tokens.onInteract(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, token, null, BlockFace.SELF, EquipmentSlot.HAND));
    }

    @Test
    void setsAnExplicitTokenItemModel() {
        ItemMeta meta = mock(ItemMeta.class);
        CosmeticTokens.applyItemModel(meta, "xcosmetics:token/buckeye_wings");
        verify(meta).setItemModel(NamespacedKey.fromString("xcosmetics:token/buckeye_wings"));
    }

    @Test
    void preservesTheBaseItemModelWhenNoOverrideIsConfigured() {
        ItemMeta meta = mock(ItemMeta.class);
        CosmeticTokens.applyItemModel(meta, "");
        verifyNoInteractions(meta);
    }

    @Test
    void rejectsAnInvalidTokenItemModel() {
        ItemMeta meta = mock(ItemMeta.class);
        assertThrows(IllegalArgumentException.class, () -> CosmeticTokens.applyItemModel(meta, "XCosmetics:Invalid Model"));
        verifyNoInteractions(meta);
    }
}
