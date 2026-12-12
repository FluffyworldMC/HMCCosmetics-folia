package com.hibiscusmc.hmccosmetics.token;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeEqualityPredicate;
import net.luckperms.api.node.types.PermissionNode;
import org.bukkit.Bukkit;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

final class LuckPermsTokenGrants {
    private LuckPermsTokenGrants() {}

    static boolean isAvailable() {
        return Bukkit.getServicesManager().load(LuckPerms.class) != null;
    }

    static CompletableFuture<Boolean> grant(UUID playerId, String permission) {
        LuckPerms luckPerms = Bukkit.getServicesManager().load(LuckPerms.class);
        if (luckPerms == null) return CompletableFuture.completedFuture(false);

        User user = luckPerms.getUserManager().getUser(playerId);
        if (user == null) return CompletableFuture.completedFuture(false);

        Node node = PermissionNode.builder(permission).build();
        Node denied = PermissionNode.builder(permission).value(false).build();
        if (user.data().toCollection().stream().anyMatch(existing -> NodeEqualityPredicate.EXACT.areEqual(existing, denied))) {
            return CompletableFuture.completedFuture(false);
        }
        if (!user.data().add(node).wasSuccessful()) {
            return CompletableFuture.completedFuture(false);
        }

        try {
            return luckPerms.getUserManager().saveUser(user).handle((unused, error) -> {
                if (error != null) {
                    user.data().remove(node);
                    throw new CompletionException(error);
                }
                return true;
            });
        } catch (RuntimeException error) {
            user.data().remove(node);
            return CompletableFuture.failedFuture(error);
        }
    }
}
