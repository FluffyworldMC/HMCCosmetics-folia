package com.hibiscusmc.hmccosmetics.user;

import com.hibiscusmc.hmccosmetics.util.packets.HMCCPacketManager;
import me.lojosho.hibiscuscommons.nms.NMSHandler;
import me.lojosho.hibiscuscommons.nms.NMSHandlers;
import me.lojosho.hibiscuscommons.nms.NMSPacketBuilder;
import me.lojosho.hibiscuscommons.packets.wrapper.PacketWrapper;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.Mockito.*;

class CosmeticUserOffhandTest {
    private static final AtomicInteger NEXT_ITEM = new AtomicInteger();
    @Test
    void keepsOwnerStableWhileSendingOffhandToNewViewers() {
        UUID id = UUID.randomUUID();
        CosmeticUser user = new CosmeticUser(id);
        Player owner = mock(Player.class);
        Player viewer = mock(Player.class);
        Player newcomer = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        Location location = new Location(null, 0, 64, 0);
        ItemStack offhand = stack();
        ItemStack real = stack();
        ItemStack head = stack();
        Map<EquipmentSlot, ItemStack> items = Map.of(EquipmentSlot.OFF_HAND, offhand, EquipmentSlot.HEAD, head);
        NMSHandler handler = mock(NMSHandler.class);
        NMSPacketBuilder builder = mock(NMSPacketBuilder.class);
        PacketWrapper equipment = mock(PacketWrapper.class);
        PacketWrapper headOnly = mock(PacketWrapper.class);
        when(owner.getUniqueId()).thenReturn(id);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(newcomer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(owner.getEntityId()).thenReturn(1);
        when(owner.getLocation()).thenReturn(location);
        when(owner.getInventory()).thenReturn(inventory);
        when(inventory.getItem(EquipmentSlot.OFF_HAND)).thenReturn(real);
        when(handler.getPacketBuilder()).thenReturn(builder);
        when(builder.buildEntityEquipmentSlotUpdatePacket(1, items)).thenReturn(equipment);
        when(builder.buildEntityEquipmentSlotUpdatePacket(1, Map.of(EquipmentSlot.HEAD, head))).thenReturn(headOnly);

        try (var handlers = mockStatic(NMSHandlers.class);
             var packets = mockStatic(HMCCPacketManager.class)) {
            handlers.when(NMSHandlers::getHandler).thenReturn(handler);
            packets.when(() -> HMCCPacketManager.getViewers(location))
                    .thenAnswer(call -> new ArrayList<>(List.of(owner, viewer)));
            user.sendEquipmentUpdates(owner, items, false);
            verify(equipment).sendPacket(List.of(viewer, owner));

            packets.when(() -> HMCCPacketManager.getViewers(location))
                    .thenAnswer(call -> new ArrayList<>(List.of(owner, viewer, newcomer)));
            user.sendEquipmentUpdates(owner, items, false);
            verify(equipment).sendPacket(List.of(viewer, newcomer));
            verify(headOnly).sendPacket(List.of(owner));
            verifyNoMoreInteractions(equipment, headOnly);

            // Explicit refreshes and client/world resets must restore the hand.
            user.sendEquipmentUpdates(owner, items, true);
            verify(equipment).sendPacket(List.of(viewer, newcomer, owner));
            user.invalidateSelfOffhand();
            user.sendEquipmentUpdates(owner, items, false);
            verify(equipment, times(2)).sendPacket(List.of(viewer, newcomer, owner));

            // Even when a different real item is covered by the same cosmetic,
            // repair the owner after the server changed their physical inventory.
            ItemStack changedReal = stack();
            when(inventory.getItem(EquipmentSlot.OFF_HAND)).thenReturn(changedReal);
            user.sendEquipmentUpdates(owner, items, false);
            verify(equipment, times(3)).sendPacket(List.of(viewer, newcomer, owner));
        }
    }

    @Test
    void sendsOnlyWhenTheOwnersOffhandChangesWithNoOtherViewers() {
        UUID id = UUID.randomUUID();
        CosmeticUser user = new CosmeticUser(id);
        Player owner = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        Location location = new Location(null, 0, 64, 0);
        ItemStack first = stack();
        ItemStack second = stack();
        ItemStack real = stack();
        NMSHandler handler = mock(NMSHandler.class);
        NMSPacketBuilder builder = mock(NMSPacketBuilder.class);
        PacketWrapper packet = mock(PacketWrapper.class);
        when(owner.getUniqueId()).thenReturn(id);
        when(owner.getEntityId()).thenReturn(1);
        when(owner.getLocation()).thenReturn(location);
        when(owner.getInventory()).thenReturn(inventory);
        when(inventory.getItem(EquipmentSlot.OFF_HAND)).thenReturn(real);
        when(handler.getPacketBuilder()).thenReturn(builder);
        when(builder.buildEntityEquipmentSlotUpdatePacket(eq(1), anyMap())).thenReturn(packet);

        try (var handlers = mockStatic(NMSHandlers.class);
             var packets = mockStatic(HMCCPacketManager.class)) {
            handlers.when(NMSHandlers::getHandler).thenReturn(handler);
            packets.when(() -> HMCCPacketManager.getViewers(location))
                    .thenAnswer(call -> new ArrayList<>(List.of(owner)));
            user.sendEquipmentUpdates(owner, Map.of(EquipmentSlot.OFF_HAND, first), false);
            // The item is a different Java wrapper with identical serialized components.
            ItemStack equivalent = stack(first.serializeAsBytes());
            user.sendEquipmentUpdates(owner, Map.of(EquipmentSlot.OFF_HAND, equivalent), false);
            user.sendEquipmentUpdates(owner, Map.of(EquipmentSlot.OFF_HAND, first), false);
            verify(packet, times(1)).sendPacket(List.of(owner));
            user.sendEquipmentUpdates(owner, Map.of(EquipmentSlot.OFF_HAND, second), false);
            verify(packet, times(2)).sendPacket(List.of(owner));

            // A custom stack whose component codec throws must not break the entity task.
            ItemStack incompatible = mock(ItemStack.class);
            when(incompatible.serializeAsBytes()).thenThrow(new ClassCastException("incompatible component"));
            user.sendEquipmentUpdates(owner, Map.of(EquipmentSlot.OFF_HAND, incompatible), false);
            user.sendEquipmentUpdates(owner, Map.of(EquipmentSlot.OFF_HAND, incompatible), false);
            verify(packet, times(4)).sendPacket(List.of(owner));

            // Recover deduplication once the offending item is replaced.
            user.sendEquipmentUpdates(owner, Map.of(EquipmentSlot.OFF_HAND, first), false);
            user.sendEquipmentUpdates(owner, Map.of(EquipmentSlot.OFF_HAND, equivalent), false);
            verify(packet, times(5)).sendPacket(List.of(owner));
            verify(first, never()).clone();
            verify(equivalent, never()).clone();
        }
    }

    private static ItemStack stack() {
        return stack(new byte[] {(byte) NEXT_ITEM.incrementAndGet()});
    }

    private static ItemStack stack(byte[] data) {
        ItemStack item = mock(ItemStack.class);
        when(item.serializeAsBytes()).thenAnswer(call -> data.clone());
        return item;
    }
}
