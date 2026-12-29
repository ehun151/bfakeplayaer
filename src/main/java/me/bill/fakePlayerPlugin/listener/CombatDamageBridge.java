package me.bill.fakePlayerPlugin.listener;

import java.lang.reflect.Method;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;

import me.bill.fakePlayerPlugin.FakePlayerPlugin;
import me.bill.fakePlayerPlugin.config.Config;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayer;
import me.bill.fakePlayerPlugin.fakeplayer.FakePlayerManager;
import me.bill.fakePlayerPlugin.util.FppLogger;

/**
 * Bridges Combat's optional custom hit event to the normal Bukkit damage pipeline for FPP bots.
 *
 * <p>Combat is intentionally not a compile-time dependency. The event is resolved through the
 * Combat plugin class loader, so FPP remains installable on servers that do not use Combat.
 */
public final class CombatDamageBridge implements Listener {

    private static final String EVENT_CLASS_NAME = "net.blood.combat.events.CombatEntityDamageEvent";

    private final FakePlayerManager manager;
    private final Method targetGetter;
    private final Method damagerGetter;
    private final Method damageGetter;
    private final Method handledGetter;
    private final Method handledSetter;

    private CombatDamageBridge(
            FakePlayerManager manager,
            Method targetGetter,
            Method damagerGetter,
            Method damageGetter,
            Method handledGetter,
            Method handledSetter) {
        this.manager = manager;
        this.targetGetter = targetGetter;
        this.damagerGetter = damagerGetter;
        this.damageGetter = damageGetter;
        this.handledGetter = handledGetter;
        this.handledSetter = handledSetter;
    }

    /** Registers the bridge when the optional Combat plugin is present and enabled. */
    public static void register(FakePlayerPlugin plugin, FakePlayerManager manager) {
        Plugin combat = Bukkit.getPluginManager().getPlugin("Combat");
        if (combat == null || !combat.isEnabled()) return;

        try {
            Class<?> eventClass = Class.forName(EVENT_CLASS_NAME, true, combat.getClass().getClassLoader());
            if (!Event.class.isAssignableFrom(eventClass)) {
                FppLogger.debug("CombatDamageBridge: Combat event is not a Bukkit event");
                return;
            }

            Method targetGetter = eventClass.getMethod("getTarget");
            Method damagerGetter = eventClass.getMethod("getDamager");
            Method damageGetter = eventClass.getMethod("getDamage");
            Method handledGetter;
            try {
                handledGetter = eventClass.getMethod("getHandled");
            } catch (NoSuchMethodException ignored) {
                handledGetter = eventClass.getMethod("isHandled");
            }
            Method handledSetter = eventClass.getMethod("setHandled", boolean.class);

            CombatDamageBridge bridge = new CombatDamageBridge(
                    manager, targetGetter, damagerGetter, damageGetter, handledGetter, handledSetter);
            EventExecutor executor = (listener, event) -> ((CombatDamageBridge) listener).handle(event);
            Bukkit.getPluginManager().registerEvent(
                    eventClass.asSubclass(Event.class),
                    bridge,
                    EventPriority.LOWEST,
                    executor,
                    plugin);
            FppLogger.info("Combat damage compatibility enabled for FPP bots.");
        } catch (Throwable t) {
            FppLogger.debug("CombatDamageBridge unavailable: " + t.getMessage());
        }
    }

    private void handle(Event event) {
        try {
            Object targetValue = targetGetter.invoke(event);
            if (!(targetValue instanceof Player target)) return;

            FakePlayer fp = manager.getByEntity(target);
            if (fp == null) fp = manager.getByUuid(target.getUniqueId());
            if (fp == null || !target.isValid() || target.isDead()) return;
            if (Boolean.TRUE.equals(handledGetter.invoke(event))) return;

            Object damageValue = damageGetter.invoke(event);
            if (!(damageValue instanceof Number number)) return;
            double damage = number.doubleValue();
            if (!Double.isFinite(damage) || damage <= 0.0) return;

            Entity damager = null;
            Object damagerValue = damagerGetter.invoke(event);
            if (damagerValue instanceof Entity entity) damager = entity;

            // Combat callers skip their own target.damage() when handled=true. Apply the hit here
            // so FPP can keep the normal Bukkit armour, hurt animation and death handling.
            handledSetter.invoke(event, true);
            FakePlayerEntityListener.applyCombatDamage(target, damager, damage);
            Config.debugNmsDamage(
                    "Combat damage applied to bot=" + fp.getName() + " damage=" + String.format("%.3f", damage));
        } catch (Throwable t) {
            FppLogger.debug("CombatDamageBridge failed: " + t.getMessage());
        }
    }
}
