package cn.endvoidrescue;

import io.papermc.paper.datacomponent.DataComponentTypes;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.ShulkerBox;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

public class EndVoidRescuePlugin extends JavaPlugin implements Listener {
    private static final int MAX_BUNDLE_DEPTH = 16;
    private final Random random = new Random();
    private Config config;
    private PendingDropStore store;

    @Override
    public void onEnable() {
        config = new Config(this);          // 构造内已 reload 一次
        applySettings();                    // 不再缓存第二层配置字段
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("EndVoidRescue enabled");
    }

    @Override
    public void onDisable() {
        if (store != null) {
            store.save();
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("endvoidrescue")) {
            return false;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("endvoidrescue.reload")) {
                sender.sendMessage("You do not have permission to reload EndVoidRescue.");
                return true;
            }
            reloadAll();
            sender.sendMessage("EndVoidRescue configuration reloaded.");
            return true;
        }
        return false;
    }

    /** 配置刷新的唯一入口：重建快照，并同步重建依赖配置的 store。 */
    void reloadAll() {
        config.reload();
        applySettings();
    }

    private void applySettings() {
        // 必须先落盘：重建 store 会从磁盘重新加载，否则内存中的待返还记录会丢。
        if (store != null) {
            store.save();
        }
        store = new PendingDropStore(getDataFolder(), getLogger(), config.settings.immediateSave());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!shouldRescue(player)) {
            return;
        }
        event.setKeepInventory(true);
        event.getDrops().clear();
        UUID playerId = player.getUniqueId();
        List<ItemStack> pending = store.get(playerId);
        processInventory(player.getInventory(), pending);
        if (pending.isEmpty()) {
            store.remove(playerId);
        } else {
            store.put(playerId, mergeIfConfigured(pending));
        }
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        List<ItemStack> pending = store.get(playerId);
        if (pending.isEmpty()) {
            store.remove(playerId);
            return;
        }
        Location respawnLocation = event.getRespawnLocation();
        burst(player, respawnLocation, pending);
        store.remove(playerId);
    }

    private boolean shouldRescue(Player player) {
        if (player.getWorld().getEnvironment() != config.settings.triggerDimension()) {
            return false;
        }
        EntityDamageEvent lastDamageCause = player.getLastDamageCause();
        return lastDamageCause != null && lastDamageCause.getCause() == config.settings.triggerCause();
    }

    private void processInventory(Inventory inventory, List<ItemStack> pending) {
        int size = inventory.getSize();
        for (int slot = 0; slot < size; ++slot) {
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.getType().isAir()) {
                continue;
            }
            ItemStack processed = processItem(item, pending);
            inventory.setItem(slot, processed);
        }
    }

    private ItemStack processItem(ItemStack item, List<ItemStack> pending) {
        Material type = item.getType();
        if (isBlacklisted(type)) {
            return null;
        }
        if (Tag.SHULKER_BOXES.isTagged(type)) {
            processShulkerContents((ShulkerBox) ((BlockStateMeta) item.getItemMeta()).getBlockState(), pending);
            return null;
        }
        if (Tag.ITEMS_BUNDLES.isTagged(type)) {
            return processBundle(item, (BundleMeta) item.getItemMeta(), 0);
        }
        return stripNonCurseEnchantments(item);
    }

    private ItemStack processBundle(ItemStack bundle, BundleMeta meta, int depth) {
        if (depth >= MAX_BUNDLE_DEPTH) {
            return bundle;
        }
        List<ItemStack> processedItems = new ArrayList<>();
        for (ItemStack content : meta.getItems()) {
            if (content == null || content.getType().isAir() || isBlacklisted(content.getType())) {
                continue;
            }
            content=content.getItemMeta()instanceof BundleMeta childMeta?processBundle(content, childMeta, depth + 1):stripNonCurseEnchantments(content);
            processedItems.add(content);
        }
        meta.setItems(processedItems);
        bundle.setItemMeta(meta);
        return bundle;
    }

    private void processShulkerContents(ShulkerBox box, List<ItemStack> pending) {
        for (ItemStack content : box.getInventory().getContents()) {
            if (content == null) {
                continue;
            }
            Material type = content.getType();
            if (type.isAir() || isBlacklisted(type)) {
                continue;
            }
            ItemStack leaf = content.clone();
            leaf=leaf.getItemMeta()instanceof BundleMeta bundleMeta?processBundle(leaf, bundleMeta, 0):stripNonCurseEnchantments(leaf);
            pending.add(leaf);
        }
    }

    private boolean isBlacklisted(Material material) {
        return config.settings.blacklist().contains(material);
    }

    private ItemStack stripNonCurseEnchantments(ItemStack item) {
        if (!config.settings.removeNonCurseEnchantments()) {
            return item;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof EnchantmentStorageMeta stored) {
            if (!stored.hasStoredEnchant(Enchantment.MENDING)) {
                return item;
            }
            for (Enchantment e : stored.getStoredEnchants().keySet()) {
                if (!isCurse(e)) {
                    stored.removeStoredEnchant(e);
                }
            }
            if (!stored.hasStoredEnchants() && item.getType() == Material.ENCHANTED_BOOK) {
                ItemStack book = ItemStack.of(Material.BOOK, item.getAmount());
                book.copyDataFrom(item, type -> type != DataComponentTypes.STORED_ENCHANTMENTS
                        && type != DataComponentTypes.REPAIR_COST
                        && type != DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE
                        && type != DataComponentTypes.RARITY);
                return book;
            }
        } else {
            if (!meta.hasEnchant(Enchantment.MENDING)) {
                return item;
            }
            for (Enchantment e : meta.getEnchants().keySet()) {
                if (!isCurse(e)) {
                    meta.removeEnchant(e);
                }
            }
        }
        item.setItemMeta(meta);
        item.resetData(DataComponentTypes.REPAIR_COST);
        return item;
    }

    private boolean isCurse(Enchantment enchantment) {
        return enchantment.equals(Enchantment.VANISHING_CURSE) || enchantment.equals(Enchantment.BINDING_CURSE);
    }

    private List<ItemStack> mergeIfConfigured(List<ItemStack> items) {
        if (!config.settings.mergeSimilarItems()) {
            return items;
        }
        List<ItemStack> merged = new ArrayList<>();
        for (ItemStack item : items) {
            int remaining = item.getAmount();
            for (ItemStack existing : merged) {
                if (!existing.isSimilar(item)) {
                    continue;
                }
                int capacity = existing.getMaxStackSize() - existing.getAmount();
                int added = Math.min(capacity, remaining);
                existing.setAmount(existing.getAmount() + added);
                remaining -= added;
                if (remaining == 0) {
                    break;
                }
            }
            while (remaining > 0) {
                ItemStack part = item.clone();
                int amount = Math.min(item.getMaxStackSize(), remaining);
                part.setAmount(amount);
                merged.add(part);
                remaining -= amount;
            }
        }
        return merged;
    }

    private void burst(Player player, Location location, List<ItemStack> items) {
        World world = location.getWorld();
        if (!world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) {
            world.getChunkAt(location);
        }
        double radius = config.settings.burstRadius();
        int pickupDelay = Math.max(0, config.settings.pickupDelayTicks());
        double centerX = location.getBlockX() + 0.5;
        double centerZ = location.getBlockZ() + 0.5;
        double dropY = location.getY() + 1.0;
        for (ItemStack item : items) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = Math.sqrt(random.nextDouble()) * radius;
            double offsetX = Math.cos(angle) * distance;
            double offsetZ = Math.sin(angle) * distance;
            Location dropLocation = new Location(world, centerX + offsetX, dropY, centerZ + offsetZ);
            Item entity = world.dropItem(dropLocation, item);
            entity.setPickupDelay(pickupDelay);
            entity.setVelocity(new Vector((random.nextDouble() - 0.5) * 0.08, 0, (random.nextDouble() - 0.5) * 0.08));
        }
        getLogger().info("Released " + items.size() + " pending item stack(s) for " + player.getName());
    }
}
