package com.hibiscusmc.hmccosmetics.token;

import com.hibiscusmc.hmccosmetics.HMCCosmeticsPlugin;
import com.hibiscusmc.hmccosmetics.cosmetic.Cosmetic;
import com.hibiscusmc.hmccosmetics.cosmetic.Cosmetics;
import com.hibiscusmc.hmccosmetics.util.HMCCServerUtils;
import com.hibiscusmc.hmccosmetics.util.MessagesUtil;
import me.lojosho.hibiscuscommons.config.serializer.ItemSerializer;
import me.lojosho.shaded.configurate.ConfigurationNode;
import me.lojosho.shaded.configurate.serialize.SerializationException;
import me.lojosho.shaded.configurate.yaml.YamlConfigurationLoader;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class CosmeticTokens implements Listener {
    private static final String CONFIG_FILE = "tokens.yml";

    private final HMCCosmeticsPlugin plugin;
    private final NamespacedKey cosmeticKey;
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final Map<UUID, ItemStack> refunds = new ConcurrentHashMap<>();
    private volatile ConfigurationNode configuration;

    public CosmeticTokens(HMCCosmeticsPlugin plugin) {
        this.plugin = plugin;
        this.cosmeticKey = new NamespacedKey(plugin, "unlock_cosmetic");
    }

    public void reload() {
        var path = plugin.getDataFolder().toPath().resolve(CONFIG_FILE);
        try {
            if (Files.notExists(path)) plugin.saveResource(CONFIG_FILE, false);
            configuration = YamlConfigurationLoader.builder().path(path).build().load();
        } catch (IOException | IllegalArgumentException error) {
            plugin.getLogger().log(Level.WARNING, "Could not load " + CONFIG_FILE, error);
        }
    }

    public void give(CommandSender sender, String[] args, boolean silent) {
        int amount = giveAmount(args);
        if (amount == 0) {
            tell(sender, "token-give-usage", silent);
            return;
        }
        ConfigurationNode config = configuration;
        if (!enabled(config)) {
            tell(sender, "token-disabled", silent);
            return;
        }
        if (!luckPermsAvailable()) {
            tell(sender, "token-no-luckperms", silent);
            return;
        }
        Cosmetic cosmetic = Cosmetics.getCosmetic(args[0]);
        if (cosmetic == null || !cosmetic.requiresPermission()) {
            tell(sender, "token-invalid-cosmetic", silent);
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            tell(sender, "invalid-player", silent);
            return;
        }

        HMCCServerUtils.runOnEntityLater(target, () -> {
            if (!target.isOnline()) {
                reply(sender, "invalid-player", TagResolver.empty(), silent);
                return;
            }
            try {
                ItemStack token = createItem(config, cosmetic);
                giveItems(target, token, amount);
            } catch (SerializationException | IllegalArgumentException | IllegalStateException error) {
                plugin.getLogger().log(Level.WARNING, "Could not create unlock token for " + cosmetic.getId(), error);
                reply(sender, "token-invalid-item", TagResolver.empty(), silent);
                return;
            }
            TagResolver tags = TagResolver.resolver(tags(cosmetic),
                    Placeholder.unparsed("amount", Integer.toString(amount)),
                    Placeholder.unparsed("player", target.getName()));
            reply(sender, "token-given", tags, silent);
        }, 0);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        EquipmentSlot hand = event.getHand();
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) return;
        String id = tokenId(event.getItem());
        if (id == null) return;

        // Plain items can arrive pre-cancelled for air clicks. Still deny normal item/block use.
        boolean itemDenied = event.getAction() == Action.RIGHT_CLICK_BLOCK && event.useItemInHand() == Event.Result.DENY;
        event.setCancelled(true);
        if (itemDenied) return;

        Player player = event.getPlayer();
        if (!enabled(configuration)) {
            MessagesUtil.sendMessage(player, "token-disabled");
            return;
        }
        if (!luckPermsAvailable()) {
            MessagesUtil.sendMessage(player, "token-no-luckperms");
            return;
        }
        Cosmetic cosmetic = Cosmetics.getCosmetic(id);
        if (cosmetic == null || !cosmetic.requiresPermission()) {
            MessagesUtil.sendMessage(player, "token-invalid-cosmetic");
            return;
        }
        TagResolver tags = tags(cosmetic);
        if (player.hasPermission(cosmetic.getPermission())) {
            MessagesUtil.sendMessage(player, "token-already-unlocked", tags);
            return;
        }

        PlayerInventory inventory = player.getInventory();
        ItemStack held = inventory.getItem(hand);
        if (!id.equals(tokenId(held))) return;

        UUID playerId = player.getUniqueId();
        if (deliverRefund(player)) return;
        if (!pending.add(playerId)) {
            MessagesUtil.sendMessage(player, "token-pending");
            return;
        }

        ItemStack token = held.asOne();
        inventory.setItem(hand, held.getAmount() == 1 ? null : held.asQuantity(held.getAmount() - 1));
        try {
            LuckPermsTokenGrants.grant(playerId, cosmetic.getPermission()).whenComplete((granted, error) ->
                    finishRedemption(playerId, token, tags, Boolean.TRUE.equals(granted), error));
        } catch (RuntimeException error) {
            finishRedemption(playerId, token, tags, false, error);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        deliverRefund(event.getPlayer());
    }

    private void finishRedemption(UUID playerId, ItemStack token, TagResolver tags, boolean granted, Throwable error) {
        if (error != null) {
            plugin.getLogger().log(Level.WARNING, "Could not save cosmetic unlock for " + playerId, error);
        }
        if (!granted) refunds.put(playerId, token);
        pending.remove(playerId);

        Player player = Bukkit.getPlayer(playerId);
        if (player == null) return;
        HMCCServerUtils.runOnEntityLater(player, () -> {
            if (!player.isOnline()) return;
            if (granted) {
                MessagesUtil.sendMessage(player, "token-unlocked", tags);
            } else if (deliverRefund(player, token)) {
                MessagesUtil.sendMessage(player, "token-refunded", tags);
            }
        }, 0);
    }

    private boolean deliverRefund(Player player) {
        ItemStack token = refunds.get(player.getUniqueId());
        if (token == null || !deliverRefund(player, token)) return false;
        MessagesUtil.sendMessage(player, "token-refunds-delivered");
        return true;
    }

    private boolean deliverRefund(Player player, ItemStack token) {
        if (!refunds.remove(player.getUniqueId(), token)) return false;
        giveItems(player, token, 1);
        return true;
    }

    private ItemStack createItem(ConfigurationNode config, Cosmetic cosmetic) throws SerializationException {
        String material = cosmetic.getMaterial();
        ItemStack cosmeticItem = cosmetic.getItem();
        TokenItemConfig appearance = tokenItemConfig(config, cosmetic.getId(), material,
                cosmeticItem != null && !cosmeticItem.getType().isAir());
        ConfigurationNode item = appearance.item();
        TagResolver tags = tags(cosmetic);
        String name = item.node("name").getString("<cosmetic_name>");
        List<Component> lore = item.node("lore").getList(String.class, List.of()).stream()
                .map(line -> TokenText.format(line, tags))
                .toList();
        item.removeChild("name");
        item.removeChild("lore");
        // An API-provided cosmetic may have a display stack but no material ID to resolve.
        ItemStack stack = appearance.inheritAppearance() && (material == null || material.isBlank())
                ? cosmeticItem : ItemSerializer.INSTANCE.deserialize(ItemStack.class, item);
        if (stack == null || stack.getType().isAir()) throw new IllegalArgumentException("Token item has no valid material");
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) throw new IllegalArgumentException("Token item cannot store cosmetic ID");
        if (appearance.inheritAppearance()) {
            ItemMeta cosmeticMeta = cosmeticItem == null ? null : cosmeticItem.getItemMeta();
            inheritCosmeticModel(meta, cosmeticMeta);
            ConfigurationNode cosmeticConfig = cosmetic.getConfig();
            if (cosmeticConfig != null && !meta.hasItemModel()) {
                applyItemModel(meta, cosmeticConfig.node("item", "item_model").getString(""));
            }
        }
        applyItemModel(meta, item.node("item_model").getString(""));
        meta.displayName(TokenText.format(name, tags));
        meta.lore(lore);
        meta.getPersistentDataContainer().set(cosmeticKey, PersistentDataType.STRING, cosmetic.getId());
        stack.setItemMeta(meta);
        return stack.asOne();
    }

    record TokenItemConfig(ConfigurationNode item, boolean inheritAppearance) {}

    static TokenItemConfig tokenItemConfig(ConfigurationNode config, String cosmeticId, String cosmeticMaterial,
                                           boolean hasDisplayItem) throws SerializationException {
        ConfigurationNode overrides = config.node("cosmetics", cosmeticId, "item");
        boolean hasMaterial = cosmeticMaterial != null && !cosmeticMaterial.isBlank();
        boolean inheritAppearance = overrides.node("material").getString("").isBlank() && (hasMaterial || hasDisplayItem);
        ConfigurationNode item = config.node("item").copy();
        overrides.childrenMap().forEach((key, value) -> item.node(key).from(value));
        if (inheritAppearance) {
            if (hasMaterial) {
                item.node("material").set(cosmeticMaterial);
            }
            if (overrides.node("item_model").virtual()) {
                item.removeChild("item_model");
            }
        }
        return new TokenItemConfig(item, inheritAppearance);
    }

    static void inheritCosmeticModel(ItemMeta token, ItemMeta cosmetic) {
        if (cosmetic == null) return;
        if (cosmetic.hasItemModel()) token.setItemModel(cosmetic.getItemModel());
        if (cosmetic.hasCustomModelDataComponent()) {
            token.setCustomModelDataComponent(cosmetic.getCustomModelDataComponent());
        }
    }

    static void applyItemModel(ItemMeta meta, String model) {
        if (model.isBlank()) return;
        NamespacedKey key = NamespacedKey.fromString(model.trim());
        if (key == null) throw new IllegalArgumentException("Invalid token item_model: " + model);
        meta.setItemModel(key);
    }

    private String tokenId(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return null;
        return stack.getItemMeta().getPersistentDataContainer().get(cosmeticKey, PersistentDataType.STRING);
    }

    private static TagResolver tags(Cosmetic cosmetic) {
        ConfigurationNode config = cosmetic.getConfig();
        String name = config == null ? null : config.node("item", "name").getString();
        ItemStack item = cosmetic.getItem();
        Component displayName = name == null || name.isBlank()
                ? (item == null ? Component.text(cosmetic.getId()) : item.effectiveName())
                : TokenText.parse(name, TagResolver.empty());
        return TagResolver.resolver(
                Placeholder.component("cosmetic_name", displayName),
                Placeholder.unparsed("cosmetic_id", cosmetic.getId()),
                Placeholder.unparsed("cosmetic_permission", cosmetic.getPermission()));
    }

    private static void giveItems(Player player, ItemStack token, int amount) {
        List<ItemStack> stacks = new ArrayList<>();
        int maxStack = token.getMaxStackSize();
        for (int remaining = amount; remaining > 0; remaining -= maxStack) {
            stacks.add(token.asQuantity(Math.min(maxStack, remaining)));
        }
        player.getInventory().addItem(stacks.toArray(ItemStack[]::new)).values()
                .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
    }

    private static int giveAmount(String[] args) {
        if (args.length == 2) return 1;
        if (args.length != 3) return 0;
        try {
            int amount = Integer.parseInt(args[2]);
            return amount >= 1 && amount <= 64 ? amount : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private boolean luckPermsAvailable() {
        return plugin.getServer().getPluginManager().isPluginEnabled("LuckPerms") && LuckPermsTokenGrants.isAvailable();
    }

    private static boolean enabled(ConfigurationNode config) {
        return config != null && config.node("enabled").getBoolean(true);
    }

    private static void tell(CommandSender sender, String key, boolean silent) {
        if (!silent) MessagesUtil.sendMessage(sender, key);
    }

    private static void reply(CommandSender sender, String key, TagResolver tags, boolean silent) {
        if (silent) return;
        if (sender instanceof Player player) {
            HMCCServerUtils.runOnEntityLater(player, () -> {
                if (player.isOnline()) MessagesUtil.sendMessage(player, key, tags);
            }, 0);
        } else {
            HMCCosmeticsPlugin.getScheduler().runTask(() -> MessagesUtil.sendMessage(sender, key, tags));
        }
    }
}
