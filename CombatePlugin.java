package com.combate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class CombatePlugin extends JavaPlugin implements Listener {

    /** Duração do combate em segundos. */
    private static final int COMBAT_SECONDS = 20;

    private static final String MSG_COMANDO = "Saia de combate para usar comandos!";
    private static final String BYPASS_PERM = "combate.bypass";

    private static final class Tag {
        int seconds = COMBAT_SECONDS;
        UUID opponentId;
        String opponentName;

        Tag(UUID opponentId, String opponentName) {
            this.opponentId = opponentId;
            this.opponentName = opponentName;
        }
    }

    private final Map<UUID, Tag> tags = new HashMap<>();
    /** Jogadores que estão morrendo por deslogar em combate. */
    private final Set<UUID> loggedOut = new HashSet<>();

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
    }

    // ---------------------------------------------------------------- contagem

    private void tick() {
        Iterator<Map.Entry<UUID, Tag>> it = tags.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Tag> entry = it.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                it.remove();
                continue;
            }
            Tag tag = entry.getValue();
            tag.seconds--;
            showCount(player, tag.seconds);
            if (tag.seconds <= 0) {
                it.remove();
                clearLater(player);
            }
        }
    }

    private void showCount(Player player, int seconds) {
        player.sendActionBar(Component.text("Combate: " + seconds, NamedTextColor.RED));
    }

    /** Some o texto da tela logo depois do "Combate: 0". */
    private void clearLater(Player player) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (player.isOnline() && !tags.containsKey(player.getUniqueId())) {
                player.sendActionBar(Component.empty());
            }
        }, 15L);
    }

    private void clearNow(Player player) {
        if (player != null && player.isOnline()) {
            player.sendActionBar(Component.empty());
        }
    }

    private void tag(Player player, Player opponent) {
        Tag tag = new Tag(opponent.getUniqueId(), opponent.getName());
        tags.put(player.getUniqueId(), tag);
        showCount(player, COMBAT_SECONDS);
    }

    // ----------------------------------------------------------------- eventos

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Player attacker = null;
        Entity damager = event.getDamager();
        if (damager instanceof Player p) {
            attacker = p;
        } else if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            attacker = p;
        }
        if (attacker == null || attacker.equals(victim)) return;

        tag(attacker, victim);
        tag(victim, attacker);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!tags.containsKey(player.getUniqueId())) return;
        if (player.hasPermission(BYPASS_PERM)) return;

        event.setCancelled(true);
        player.sendMessage(Component.text(MSG_COMANDO, NamedTextColor.RED));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Tag tag = tags.remove(id);

        if (tag == null) return;
        if (Bukkit.isStopping()) return;   // não mata ninguém no desligamento do servidor
        if (player.isDead()) return;

        // O adversário sai do combate (o inimigo não está mais aqui)
        Tag other = tags.get(tag.opponentId);
        if (other != null && id.equals(other.opponentId)) {
            tags.remove(tag.opponentId);
            clearNow(Bukkit.getPlayer(tag.opponentId));
        }

        // Mata o jogador -> os itens dropam normalmente
        loggedOut.add(id);
        pendingKiller.put(id, tag.opponentName);
        try {
            player.setHealth(0.0); // dispara o PlayerDeathEvent (onDeath define a mensagem)
        } finally {
            loggedOut.remove(id);
            pendingKiller.remove(id);
        }
    }

    /** Nome do adversário usado na mensagem de morte por logout. */
    private final Map<UUID, String> pendingKiller = new HashMap<>();

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent event) {
        Player dead = event.getEntity();
        UUID id = dead.getUniqueId();

        if (loggedOut.contains(id)) {
            String killer = pendingKiller.getOrDefault(id, "outro jogador");
            event.deathMessage(Component.text(
                    dead.getName() + " deslogou em combate e morreu para " + killer,
                    NamedTextColor.RED));
        }

        // Quem morreu sai do combate; quem estava lutando com ele também
        Tag tag = tags.remove(id);
        clearNow(dead);
        if (tag != null) {
            Tag other = tags.get(tag.opponentId);
            if (other != null && id.equals(other.opponentId)) {
                tags.remove(tag.opponentId);
                clearNow(Bukkit.getPlayer(tag.opponentId));
            }
        }
    }
}
