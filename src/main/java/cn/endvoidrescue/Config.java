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
    private final JavaPlugin plugin;
    private final FileConfiguration config;
    private final String defaultTriggerDimension;
    private final String defaultTriggerCause;

    Config(JavaPlugin plugin) {
        this.plugin = plugin;
        plugin.saveDefaultConfig();
        this.config = plugin.getConfig();
        Configuration defaults=config.getDefaults();
        this.defaultTriggerDimension = defaults.getString("trigger-dimension");
        this.defaultTriggerCause = defaults.getString("trigger-cause");
        if(fillMissingKeys(defaults)|sanitizeValues(defaults)){
            plugin.saveConfig();
        }
    }

    private boolean fillMissingKeys(Configuration defaults) {
        List<String> addedKeys = new ArrayList<>();
        for (String path : defaults.getKeys(true)) {
            if (defaults.isConfigurationSection(path) || config.contains(path, true)) {
                continue;
            }
            config.set(path, defaults.get(path));
            addedKeys.add(path);
        }
        if (!addedKeys.isEmpty()) {
            plugin.getLogger().warning("Added missing config keys: " + String.join(", ", addedKeys));
            return true;
        }
        return false;
    }

    private boolean sanitizeValues(Configuration defaults){
        double r=config.getDouble("burst.radius");
        boolean dirty=false;
        if(!(.0<=r&&r<=.5)){
            double defaultRadius=defaults.getDouble("burst.radius");
            config.set("burst.radius",defaultRadius);
            plugin.getLogger().warning("Invalid burst radius, falling back to default: "+defaultRadius);
            dirty=true;
        }
        return dirty?true:false;
    }

    boolean saveOnShutdown() {
        String saveMode = config.getString("save-mode");
        if("shutdown".equalsIgnoreCase(saveMode)){
            return true;
        }
        if(!"immediate".equalsIgnoreCase(saveMode)){
            plugin.getLogger().warning("Unknown save mode, falling back to save immediately.");
        }
        return false;
    }

    Set<Material> blacklist() {
        Set<Material> blacklist = EnumSet.noneOf(Material.class);
        for (String name : config.getStringList("blacklist")) {
            Material material = Material.matchMaterial(name);
            if (material != null) {
                blacklist.add(material);
            } else {
                plugin.getLogger().warning("Unknown blacklist material: " + name);
            }
        }
        return blacklist;
    }

    Environment triggerDimension() {
        try {
            String value = config.getString("trigger-dimension");
            return Environment.valueOf(value);
        } catch (IllegalArgumentException exception) {
            return Environment.valueOf(defaultTriggerDimension);
        }
    }

    DamageCause triggerCause() {
        String value = config.getString("trigger-cause");
        try {
            return DamageCause.valueOf(value);
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Unknown trigger-cause '" + value + "'; using default '" + defaultTriggerCause + "'.");
            return DamageCause.valueOf(defaultTriggerCause);
        }
    }

    boolean removeNonCurseEnchantments() {
        return config.getBoolean("remove-non-curse-enchant");
    }

    boolean mergeSimilarItems() {
        return config.getBoolean("burst.merge-similar");
    }

    double burstRadius() {
        return config.getDouble("burst.radius");
    }

    int pickupDelayTicks() {
        return config.getInt("burst.pickup-delay-ticks");
    }
}
