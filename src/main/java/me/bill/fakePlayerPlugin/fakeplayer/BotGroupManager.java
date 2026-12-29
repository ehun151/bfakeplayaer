package me.bill.fakePlayerPlugin.fakeplayer;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.bukkit.Location;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import me.bill.fakePlayerPlugin.FakePlayerPlugin;
import me.bill.fakePlayerPlugin.util.FppLogger;
import me.bill.fakePlayerPlugin.util.FppScheduler;

/** Persistent bot groups and the optional cross-group aim task. */
public final class BotGroupManager {

    private final FakePlayerPlugin plugin;
    private final FakePlayerManager bots;
    private final File file;
    private final Map<String, Group> groups = new LinkedHashMap<>();

    public BotGroupManager(FakePlayerPlugin plugin, FakePlayerManager bots) {
        this.plugin = plugin;
        this.bots = bots;
        this.file = new File(plugin.getDataFolder(), "groups.yml");
        load();
        FppScheduler.runSyncRepeating(plugin, this::tickAim, 1L, 1L);
    }

    public synchronized boolean create(String rawName) {
        String name = normalize(rawName);
        if (name == null || groups.containsKey(name)) return false;
        groups.put(name, new Group(name));
        save();
        return true;
    }

    public synchronized boolean delete(String rawName) {
        String name = normalize(rawName);
        if (name == null || groups.remove(name) == null) return false;
        save();
        return true;
    }

    public synchronized boolean exists(String rawName) {
        String name = normalize(rawName);
        return name != null && groups.containsKey(name);
    }

    public synchronized List<String> getGroupNames() {
        return new ArrayList<>(groups.keySet());
    }

    public synchronized Set<String> getMembers(String rawName) {
        String name = normalize(rawName);
        Group group = name == null ? null : groups.get(name);
        if (group == null) return Set.of();
        return Collections.unmodifiableSet(new LinkedHashSet<>(group.members));
    }

    public synchronized boolean add(String rawGroup, String rawBot) {
        String groupName = normalize(rawGroup);
        if (groupName == null || !groups.containsKey(groupName)) return false;
        List<String> names = resolveBotNames(rawBot);
        if (names.isEmpty()) return false;
        boolean changed = false;
        for (String botName : names) {
            removeFromAllGroups(botName);
            changed |= groups.get(groupName).members.add(botName);
        }
        if (changed) save();
        return changed;
    }

    public synchronized boolean remove(String rawGroup, String rawBot) {
        String groupName = normalize(rawGroup);
        Group group = groupName == null ? null : groups.get(groupName);
        if (group == null) return false;
        boolean changed = group.members.remove(normalizeBot(rawBot));
        if (changed) save();
        return changed;
    }

    public synchronized String getGroupOf(String rawBot) {
        String bot = normalizeBot(rawBot);
        if (bot == null) return null;
        for (Group group : groups.values()) {
            if (group.members.contains(bot)) return group.name;
        }
        return null;
    }

    public synchronized void copyMembership(String sourceBot, String targetBot) {
        String source = normalizeBot(sourceBot);
        String target = normalizeBot(targetBot);
        if (source == null || target == null) return;
        for (Group group : groups.values()) {
            if (group.members.contains(source)) {
                removeFromAllGroups(target);
                group.members.add(target);
                save();
                return;
            }
        }
    }

    public synchronized boolean setAim(String rawGroup, boolean enabled) {
        String name = normalize(rawGroup);
        Group group = name == null ? null : groups.get(name);
        if (group == null) return false;
        group.aimEnabled = enabled;
        save();
        return true;
    }

    public synchronized boolean isAimEnabled(String rawGroup) {
        String name = normalize(rawGroup);
        Group group = name == null ? null : groups.get(name);
        return group != null && group.aimEnabled;
    }

    public synchronized void stop() {
        save();
    }

    private void tickAim() {
        Map<String, List<FakePlayer>> live = new LinkedHashMap<>();
        synchronized (this) {
            for (Group group : groups.values()) {
                List<FakePlayer> members = new ArrayList<>();
                for (String name : group.members) {
                    FakePlayer fp = bots.getByName(name);
                    if (fp != null && fp.getPlayer() != null && fp.getPlayer().isOnline()) members.add(fp);
                }
                if (!members.isEmpty()) live.put(group.name, members);
            }
        }

        for (Map.Entry<String, List<FakePlayer>> entry : live.entrySet()) {
            if (!isAimEnabled(entry.getKey())) continue;
            for (FakePlayer source : entry.getValue()) {
                Player sourcePlayer = source.getPlayer();
                if (sourcePlayer == null || bots.isActionLocked(source.getUuid())) continue;
                if (plugin.getPathfindingService() != null
                        && plugin.getPathfindingService().isNavigating(source.getUuid())) continue;
                FakePlayer target = nearestOtherGroup(source, entry.getKey(), live);
                if (target == null || target.getPlayer() == null) continue;
                Player targetPlayer = target.getPlayer();
                Location from = sourcePlayer.getEyeLocation();
                Location to = targetPlayer.getEyeLocation();
                if (from.getWorld() != to.getWorld()) continue;
                double dx = to.getX() - from.getX();
                double dy = to.getY() - from.getY();
                double dz = to.getZ() - from.getZ();
                double horizontal = Math.sqrt(dx * dx + dz * dz);
                float yaw = (float) -Math.toDegrees(Math.atan2(dx, dz));
                float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
                FppScheduler.runAtEntity(plugin, sourcePlayer, () -> {
                    if (!sourcePlayer.isOnline()) return;
                    sourcePlayer.setRotation(yaw, pitch);
                    NmsPlayerSpawner.setHeadYaw(sourcePlayer, yaw);
                    for (Player viewer : Bukkit.getOnlinePlayers()) {
                        if (bots.getByUuid(viewer.getUniqueId()) != null) continue;
                        PacketHelper.sendRotationDirect(viewer, source, yaw, pitch, yaw, false);
                    }
                });
            }
        }
    }

    private FakePlayer nearestOtherGroup(FakePlayer source, String sourceGroup, Map<String, List<FakePlayer>> live) {
        Location origin = source.getLiveLocation();
        if (origin == null || origin.getWorld() == null) return null;
        FakePlayer best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Map.Entry<String, List<FakePlayer>> entry : live.entrySet()) {
            if (entry.getKey().equals(sourceGroup)) continue;
            for (FakePlayer candidate : entry.getValue()) {
                Location location = candidate.getLiveLocation();
                if (location == null || location.getWorld() != origin.getWorld()) continue;
                double distance = origin.distanceSquared(location);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = candidate;
                }
            }
        }
        return best;
    }

    private List<String> resolveBotNames(String rawBot) {
        String bot = normalizeBot(rawBot);
        if (bot == null) return List.of();
        if (!bot.equals("all")) return bots.getByName(bot) == null ? List.of() : List.of(bot);
        List<String> names = new ArrayList<>();
        for (FakePlayer fp : bots.getActivePlayers()) names.add(normalizeBot(fp.getName()));
        return names;
    }

    private void removeFromAllGroups(String botName) {
        if (botName == null) return;
        for (Group group : groups.values()) group.members.remove(botName);
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("groups");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            String name = normalize(key);
            if (name == null) continue;
            Group group = new Group(name);
            group.aimEnabled = section.getBoolean(key + ".aim", false);
            for (String member : section.getStringList(key + ".members")) {
                String bot = normalizeBot(member);
                if (bot != null) group.members.add(bot);
            }
            groups.put(name, group);
        }
    }

    private synchronized void save() {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        YamlConfiguration yaml = new YamlConfiguration();
        for (Group group : groups.values()) {
            yaml.set("groups." + group.name + ".aim", group.aimEnabled);
            yaml.set("groups." + group.name + ".members", new ArrayList<>(group.members));
        }
        try {
            yaml.save(file);
        } catch (IOException e) {
            FppLogger.warn("Could not save groups.yml: " + e.getMessage());
        }
    }

    private static String normalize(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.length() > 32 || !value.matches("[a-z0-9_-]+")) return null;
        return value;
    }

    private static String normalizeBot(String raw) {
        if (raw == null) return null;
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static final class Group {
        private final String name;
        private final Set<String> members = new LinkedHashSet<>();
        private boolean aimEnabled;

        private Group(String name) {
            this.name = name;
        }
    }
}
