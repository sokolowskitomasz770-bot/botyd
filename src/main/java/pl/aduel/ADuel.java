package pl.aduel;

import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.MemoryNPCDataStore;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionType;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.List;
import java.util.Random;

public class ADuel extends JavaPlugin implements Listener {

    enum Mode {
        MIECZ(Material.DIAMOND_SWORD), TOPOR(Material.DIAMOND_AXE), UHC(Material.GOLDEN_APPLE),
        POT(Material.SPLASH_POTION), SUMO(Material.SLIME_BALL), COMBO(Material.BLAZE_ROD),
        LUK(Material.BOW), BOKS(Material.LEATHER);
        final Material icon;
        Mode(Material icon) { this.icon = icon; }
    }

    enum Level {
        LATWY(14, 2.8, 0.20, 3), NORMALNY(11, 3.0, 0.26, 5), TRUDNY(9, 3.1, 0.30, 7);
        final int delay; final double reach, speed, damage;
        Level(int delay, double reach, double speed, double damage) {
            this.delay = delay; this.reach = reach; this.speed = speed; this.damage = damage;
        }
    }

    static class Menu implements InventoryHolder {
        Inventory inv;
        public Inventory getInventory() { return inv; }
    }

    private final Random random = new Random();
    private NPCRegistry registry;
    private Mode mode = Mode.MIECZ;
    private Level level = Level.NORMALNY;
    private boolean clipFarm = false;

    // trwający pojedynek (jeden naraz, bo jest jedna arena)
    private Player player;
    private NPC npc;
    private int ticks, countdown, strafe = 1, wins, losses, hits, botHits, combo, pots;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        registry = CitizensAPI.createAnonymousNPCRegistry(new MemoryNPCDataStore());
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1, 1);
    }

    @Override
    public void onDisable() { stop(); }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        String sub = args.length > 0 ? args[0].toLowerCase() : "";
        switch (sub) {
            case "arena" -> buildArena(p);
            case "start" -> start(p);
            case "stop" -> { if (p.equals(player)) stop(); }
            default -> openMenu(p);
        }
        return true;
    }

    // ---------- menu ----------
    private ItemStack icon(Material m, String name, boolean selected) {
        ItemStack item = new ItemStack(m);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text((selected ? "» " : "") + name));
        meta.setEnchantmentGlintOverride(selected);
        item.setItemMeta(meta);
        return item;
    }

    private void openMenu(Player p) {
        Menu menu = new Menu();
        menu.inv = Bukkit.createInventory(menu, 27, Component.text("ADuel"));
        for (Mode m : Mode.values()) menu.inv.setItem(m.ordinal(), icon(m.icon, m.name(), m == mode));
        menu.inv.setItem(11, icon(Material.PAPER, "Poziom: " + level, false));
        menu.inv.setItem(15, icon(Material.FIREWORK_ROCKET, "Clip farm: " + (clipFarm ? "ON" : "OFF"), clipFarm));
        menu.inv.setItem(21, icon(Material.LIME_WOOL, "START", false));
        menu.inv.setItem(23, icon(Material.RED_WOOL, "STOP", false));
        p.openInventory(menu.inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu)) return;
        e.setCancelled(true);
        Player p = (Player) e.getWhoClicked();
        if (player != null && !p.equals(player)) { p.sendMessage("Arena jest zajęta."); return; }
        int slot = e.getRawSlot();
        if (slot == 21) { p.closeInventory(); start(p); return; }
        if (slot == 23) { p.closeInventory(); stop(); return; }
        if (player != null) { p.sendMessage("Najpierw zatrzymaj walkę (STOP)."); return; }
        if (slot >= 0 && slot < Mode.values().length) mode = Mode.values()[slot];
        else if (slot == 11) level = Level.values()[(level.ordinal() + 1) % Level.values().length];
        else if (slot == 15) clipFarm = !clipFarm;
        else return;
        openMenu(p);
    }

    // ---------- arena ----------
    private Location center() { return getConfig().getLocation("arena"); }

    private void buildArena(Player p) {
        if (!p.hasPermission("aduel.arena")) { p.sendMessage("Brak uprawnień."); return; }
        if (player != null) { p.sendMessage("Najpierw zatrzymaj walkę."); return; }
        Location c = p.getLocation().getBlock().getLocation().add(0, 30, 0);
        World w = c.getWorld();
        int r = 14;
        if (c.getBlockY() + 6 >= w.getMaxHeight()) { p.sendMessage("Za wysoko."); return; }
        for (int x = -r; x <= r; x++)
            for (int z = -r; z <= r; z++)
                for (int y = -1; y <= 5; y++)
                    if (!c.clone().add(x, y, z).getBlock().getType().isAir()) {
                        p.sendMessage("Nad tobą coś stoi. Wybierz puste miejsce.");
                        return;
                    }
        for (int x = -r; x <= r; x++)
            for (int z = -r; z <= r; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d > r) continue;
                Material floor = Math.abs(d - 7) < 0.6 ? Material.RED_CONCRETE
                        : (x % 7 == 0 && z % 7 == 0) ? Material.SEA_LANTERN : Material.SMOOTH_STONE;
                c.clone().add(x, -1, z).getBlock().setType(floor);
                if (d > r - 1.5) for (int y = 0; y <= 4; y++) c.clone().add(x, y, z).getBlock().setType(Material.GLASS);
            }
        getConfig().set("arena", c.add(0.5, 0, 0.5));
        saveConfig();
        p.sendMessage("Arena gotowa! Wpisz /aduel");
    }

    // ---------- start / stop ----------
    private void start(Player p) {
        if (player != null) { p.sendMessage("Walka już trwa."); return; }
        if (center() == null || center().getWorld() == null) { p.sendMessage("Najpierw /aduel arena"); return; }
        File file = backup(p);
        if (file.exists()) { p.sendMessage("Masz nieodebrany ekwipunek, wejdź na serwer ponownie."); return; }
        YamlConfiguration y = new YamlConfiguration();
        y.set("items", java.util.Arrays.asList(p.getInventory().getContents()));
        y.set("loc", p.getLocation());
        y.set("mode", p.getGameMode().name());
        try { y.save(file); } catch (Exception ex) { p.sendMessage("Nie mogę zapisać ekwipunku."); return; }
        player = p;
        wins = losses = 0;
        p.setGameMode(GameMode.SURVIVAL);
        npc = registry.createNPC(EntityType.PLAYER, "TrainingBot");
        npc.setProtected(false);
        npc.spawn(center().clone().add(0, 0, 5));
        round();
    }

    private void stop() {
        if (player == null) return;
        Player p = player;
        player = null;
        if (npc != null) npc.destroy();
        npc = null;
        restore(p);
    }

    private File backup(Player p) { return new File(getDataFolder(), p.getUniqueId() + ".yml"); }

    @SuppressWarnings("unchecked")
    private void restore(Player p) {
        File file = backup(p);
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        p.getInventory().setContents(((List<ItemStack>) y.getList("items")).toArray(new ItemStack[0]));
        p.setGameMode(GameMode.valueOf(y.getString("mode")));
        p.teleport(y.getLocation("loc"));
        p.setMaximumNoDamageTicks(20);
        heal(p);
        file.delete();
    }

    private void heal(LivingEntity e) {
        e.setHealth(e.getAttribute(Attribute.MAX_HEALTH).getValue());
        e.setFireTicks(0);
        e.setFallDistance(0);
        if (e instanceof Player p) p.setFoodLevel(20);
    }

    private LivingEntity bot() {
        return npc != null && npc.isSpawned() ? (LivingEntity) npc.getEntity() : null;
    }

    private void round() {
        LivingEntity b = bot();
        if (player == null || b == null) return;
        player.teleport(center().clone().add(0, 0, -5));
        npc.teleport(center().clone().add(0, 0, 5), PlayerTeleportEvent.TeleportCause.PLUGIN);
        heal(player);
        heal(b);
        int noDamage = mode == Mode.COMBO ? 4 : 20;
        player.setMaximumNoDamageTicks(noDamage);
        b.setMaximumNoDamageTicks(noDamage);
        kit(player.getInventory());
        equip(b);
        hits = botHits = combo = 0;
        pots = 5;
        countdown = clipFarm ? 20 : 60;
    }

    private ItemStack item(Material m) {
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.setUnbreakable(true);
        i.setItemMeta(meta);
        return i;
    }

    private boolean armored() {
        return mode == Mode.MIECZ || mode == Mode.TOPOR || mode == Mode.UHC || mode == Mode.POT;
    }

    private ItemStack weapon() {
        return switch (mode) {
            case MIECZ, UHC, POT -> item(Material.DIAMOND_SWORD);
            case TOPOR -> item(Material.DIAMOND_AXE);
            case COMBO -> item(Material.STICK);
            case LUK -> item(Material.BOW);
            default -> new ItemStack(Material.AIR);
        };
    }

    private void kit(PlayerInventory inv) {
        inv.clear();
        inv.setItem(0, weapon());
        if (armored()) armor(player.getEquipment());
        if (mode == Mode.TOPOR) inv.setItemInOffHand(item(Material.SHIELD));
        if (mode == Mode.UHC) inv.setItem(1, new ItemStack(Material.GOLDEN_APPLE, 5));
        if (mode == Mode.LUK) inv.setItem(8, new ItemStack(Material.ARROW, 64));
        if (mode == Mode.POT) {
            ItemStack pot = new ItemStack(Material.SPLASH_POTION);
            PotionMeta meta = (PotionMeta) pot.getItemMeta();
            meta.setBasePotionType(PotionType.STRONG_HEALING);
            pot.setItemMeta(meta);
            for (int s = 1; s < 9; s++) inv.setItem(s, pot.clone());
        }
    }

    private void armor(EntityEquipment eq) {
        eq.setHelmet(item(Material.DIAMOND_HELMET));
        eq.setChestplate(item(Material.DIAMOND_CHESTPLATE));
        eq.setLeggings(item(Material.DIAMOND_LEGGINGS));
        eq.setBoots(item(Material.DIAMOND_BOOTS));
    }

    private void equip(LivingEntity b) {
        EntityEquipment eq = b.getEquipment();
        eq.clear();
        if (armored()) armor(eq);
        eq.setItemInMainHand(weapon());
    }

    // ---------- AI bota ----------
    private void tick() {
        LivingEntity b = bot();
        if (player == null || b == null) return;
        npc.faceLocation(player.getEyeLocation());
        if (countdown > 0) {
            if (countdown % 20 == 0) title(String.valueOf(countdown / 20));
            if (--countdown == 0) title("WALKA!");
            return;
        }
        ticks++;
        Location c = center();
        boolean ring = mode == Mode.SUMO || mode == Mode.BOKS;
        if (ring && flat(b.getLocation(), c) > 7.5) { end(true); return; }
        if (ring && flat(player.getLocation(), c) > 7.5) { end(false); return; }

        Vector to = player.getLocation().toVector().subtract(b.getLocation().toVector()).setY(0);
        double dist = to.length();
        if (dist > 0.01) to.normalize();
        if (ticks % 25 == 0 && random.nextBoolean()) strafe = -strafe;

        // po trafieniu nie nadpisujemy ruchu, żeby działał knockback
        if (b.isOnGround() && b.getNoDamageTicks() <= b.getMaximumNoDamageTicks() / 2) {
            double forward = mode == Mode.LUK ? (dist > 12 ? 1 : dist < 8 ? -1 : 0) : (dist > 2.5 ? 1 : -0.3);
            Vector side = new Vector(-to.getZ(), 0, to.getX()).multiply(dist < 5 ? strafe * 0.7 : 0);
            Vector move = to.clone().multiply(forward).add(side).multiply(level.speed);
            if (ring && flat(b.getLocation().add(move.clone().multiply(4)), c) > 6.5)
                move = c.toVector().subtract(b.getLocation().toVector()).setY(0).normalize().multiply(level.speed);
            move.setY(dist < 4 && level != Level.LATWY && ticks % 30 == 0 ? 0.42 : b.getVelocity().getY());
            b.setVelocity(move);
        }

        if (mode == Mode.LUK) {
            if (ticks % (level.delay * 3) == 0 && b.hasLineOfSight(player)) {
                Vector aim = player.getEyeLocation().toVector().subtract(b.getEyeLocation().toVector());
                aim.setY(aim.getY() + dist * dist * 0.006);
                b.launchProjectile(Arrow.class, aim.normalize().multiply(2.5));
            }
        } else if (ticks % level.delay == 0 && b.getEyeLocation().distance(player.getEyeLocation()) <= level.reach
                && b.hasLineOfSight(player)) {
            b.swingMainHand();
            boolean crit = !b.isOnGround() && b.getVelocity().getY() < 0;
            player.damage(level.damage * (crit ? 1.5 : 1), b);
        }

        if ((mode == Mode.POT || mode == Mode.UHC) && pots > 0 && b.getHealth() < 8 && ticks % 40 == 0) {
            b.setHealth(Math.min(b.getHealth() + 8, b.getAttribute(Attribute.MAX_HEALTH).getValue()));
            b.getWorld().spawnParticle(Particle.HEART, b.getLocation().add(0, 2, 0), 5);
            pots--;
        }
        player.sendActionBar(Component.text("Wygrane " + wins + " | Przegrane " + losses
                + " | Combo " + combo + " | Bot " + (int) Math.ceil(b.getHealth()) + " HP"));
    }

    private double flat(Location a, Location b) { return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ()); }

    private void title(String text) {
        player.showTitle(Title.title(Component.text(text), Component.empty()));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1, 1);
    }

    private void end(boolean won) {
        LivingEntity b = bot();
        if (b == null || countdown > 0) return;
        if (won) wins++; else losses++;
        if (won && clipFarm) {
            b.getWorld().strikeLightningEffect(b.getLocation());
            b.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, b.getLocation().add(0, 1, 0), 80);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1, 1);
        }
        round();
        title(won ? "WYGRANA" : "PRZEGRANA");
    }

    // ---------- zdarzenia ----------
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (player == null) return;
        boolean isPlayer = e.getEntity().equals(player);
        boolean isBot = e.getEntity().equals(bot());
        if (!isPlayer && !isBot) return;
        if (countdown > 0) { e.setCancelled(true); return; }
        if (mode == Mode.SUMO || mode == Mode.BOKS) e.setDamage(0.001);

        if (e instanceof EntityDamageByEntityEvent hit) {
            if (isBot && hit.getDamager().equals(player)) {
                hits++;
                combo++;
                if (clipFarm) e.setDamage(e.getDamage() * 1.5);
                if (mode == Mode.BOKS && hits >= 50) { later(true); return; }
            }
            if (isPlayer) {
                combo = 0;
                if (mode == Mode.BOKS && ++botHits >= 50 && !clipFarm) { later(false); return; }
            }
        }
        LivingEntity victim = (LivingEntity) e.getEntity();
        if (e.getFinalDamage() >= victim.getHealth()) {
            // w trybie clip farm nie możesz przegrać
            if (isPlayer && clipFarm) { e.setCancelled(true); heal(player); return; }
            e.setCancelled(true);
            later(isBot);
        }
    }

    private void later(boolean won) { getServer().getScheduler().runTask(this, () -> end(won)); }

    private boolean inDuel(Player p) { return p.equals(player); }

    @EventHandler public void onBreak(BlockBreakEvent e) { if (inDuel(e.getPlayer())) e.setCancelled(true); }
    @EventHandler public void onPlace(BlockPlaceEvent e) { if (inDuel(e.getPlayer())) e.setCancelled(true); }
    @EventHandler public void onDrop(PlayerDropItemEvent e) { if (inDuel(e.getPlayer())) e.setCancelled(true); }
    @EventHandler public void onPickup(EntityPickupItemEvent e) { if (e.getEntity().equals(player)) e.setCancelled(true); }
    @EventHandler public void onOpen(InventoryOpenEvent e) {
        if (e.getPlayer().equals(player) && !(e.getInventory().getHolder() instanceof Menu)) e.setCancelled(true);
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) { if (inDuel(e.getPlayer())) stop(); }
    @EventHandler public void onJoin(PlayerJoinEvent e) { restore(e.getPlayer()); }
}
