package cn.endvoidrescue;

import org.bukkit.Material;
import org.bukkit.World.Environment;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

final class Config {
    /** 一次 reload 解析出的完整快照。 */
    record Settings(
            Set<Material> blacklist,
            Environment triggerDimension,
            DamageCause triggerCause,
            boolean removeNonCurseEnchantments,
            boolean mergeSimilarItems,
            boolean immediateSave,
            double burstRadius,
            int pickupDelayTicks) {}

    private final JavaPlugin plugin;

    /**
     * 唯一的配置状态，包级可见，整体替换保证原子性。
     * 同包的调用方直接读此字段的 record accessor；不要在业务代码里改这个字段。
     */
    volatile Settings settings;

    Config(JavaPlugin plugin) {
        this.plugin = plugin;
        plugin.saveDefaultConfig();
        reload();
    }

    /** 配置生命周期的唯一入口：读盘 → 修正 → 写盘 → 解析，四步都指向同一个 cfg 对象。 */
    void reload() {
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig(); // 局部变量，生命周期仅限本次 reload
        Configuration defaults = cfg.getDefaults();
        boolean added = fillMissingKeys(cfg, defaults);
        boolean sanitized = sanitizeValues(cfg, defaults);
        if (added || sanitized) {
            plugin.saveConfig(); // 此刻 plugin 内部对象仍是 cfg
        }
        settings = parse(cfg, defaults);
    }

    private Settings parse(FileConfiguration cfg, Configuration defaults) {
        // 先解析好默认枚举，catch 分支直接复用，不再二次 valueOf。
        Environment defaultEnvironment = Environment.valueOf(defaults.getString("trigger-dimension"));
        DamageCause defaultCause = DamageCause.valueOf(defaults.getString("trigger-cause"));
        Environment environment;
        try {
            environment = Environment.valueOf(valueOr(cfg, defaults, "trigger-dimension"));
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Unknown trigger-dimension '" + cfg.getString("trigger-dimension")
                    + "'; using default '" + defaultEnvironment + "'.");
            environment = defaultEnvironment;
        }
        DamageCause damageCause;
        try {
            damageCause = DamageCause.valueOf(valueOr(cfg, defaults, "trigger-cause"));
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Unknown trigger-cause '" + cfg.getString("trigger-cause")
                    + "'; using default '" + defaultCause + "'.");
            damageCause = defaultCause;
        }
        String saveMode = cfg.getString("save-mode");
        boolean immediate = !"shutdown".equalsIgnoreCase(saveMode);
        if (immediate && !"immediate".equalsIgnoreCase(saveMode)) {
            plugin.getLogger().warning("Unknown save mode, falling back to save immediately.");
        }
        Set<Material> blacklist = EnumSet.noneOf(Material.class);
        for (String name : cfg.getStringList("blacklist")) {
            Material material = Material.matchMaterial(name);
            if (material != null) {
                blacklist.add(material);
            } else {
                plugin.getLogger().warning("Unknown blacklist material: " + name);
            }
        }
        return new Settings(
                Set.copyOf(blacklist),
                environment,
                damageCause,
                cfg.getBoolean("remove-non-curse-enchant"),
                cfg.getBoolean("burst.merge-similar"),
                immediate,
                cfg.getDouble("burst.radius"),
                cfg.getInt("burst.pickup-delay-ticks"));
    }

    private static String valueOr(Configuration cfg, Configuration defaults, String path) {
        String value = cfg.getString(path);
        return value != null ? value : defaults.getString(path);
    }

    private boolean fillMissingKeys(FileConfiguration cfg, Configuration defaults) {
        List<String> addedKeys = new ArrayList<>();
        for (String path : defaults.getKeys(true)) {
            if (defaults.isConfigurationSection(path) || cfg.contains(path, true)) {
                continue;
            }
            cfg.set(path, defaults.get(path));
            addedKeys.add(path);
        }
        if (!addedKeys.isEmpty()) {
            plugin.getLogger().warning("Added missing config keys: " + String.join(", ", addedKeys));
            return true;
        }
        return false;
    }

    private boolean sanitizeValues(FileConfiguration cfg, Configuration defaults) {
        double r = cfg.getDouble("burst.radius");
        if (.0 <= r && r <= .5) {
            return false; // 顺带拦住 NaN / ±Inf
        }
        double defaultRadius = defaults.getDouble("burst.radius");
        cfg.set("burst.radius", defaultRadius);
        plugin.getLogger().warning("Invalid burst radius, falling back to default: " + defaultRadius);
        return true;
    }
}
