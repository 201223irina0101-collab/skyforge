package ru.skyforge;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

public class SkyForge extends JavaPlugin implements Listener {
    private Extras extras;
    private File file;
    YamlConfiguration data;
    private NamespacedKey itemKey, npcKey;
    private final Map<UUID, UUID> tpa = new HashMap<>();
    private final Set<UUID> vanished = new HashSet<>();
    private final Map<String, Long> cooldown = new HashMap<>();
    static final String[] RANKS = {"player", "titan", "villager", "killer", "magister", "imperator", "dragon"};
    private static final String[] COLORS = {"§7", "§e", "§a", "§c", "§6", "§4", "§d"};
    static final int[] PRICES = {0, 20, 40, 80, 120, 180, 250};

    void prefix(Player p) {
        int r = data.getInt("rank." + p.getUniqueId());
        String n = r > 0 ? COLORS[r] + "[" + RANKS[r] + "] §f" + p.getName() : p.getName();
        p.setDisplayName(n);
        p.setPlayerListName(n);
    }

    static class Menu implements InventoryHolder {
        final String type;
        final Map<Integer, String> ids = new HashMap<>();
        Inventory inv;
        Menu(String type, String title) { this.type = type; inv = Bukkit.createInventory(this, 54, title); }
        public Inventory getInventory() { return inv; }
    }

    record Goods(Material m, int amount, long buy) {}
    private final List<Goods> shop = List.of(
        new Goods(Material.BREAD, 16, 80), new Goods(Material.COOKED_BEEF, 16, 150),
        new Goods(Material.OAK_LOG, 64, 200), new Goods(Material.STONE, 64, 100),
        new Goods(Material.IRON_INGOT, 16, 400), new Goods(Material.GOLD_INGOT, 16, 500),
        new Goods(Material.DIAMOND, 4, 1000), new Goods(Material.ENDER_PEARL, 8, 600),
        new Goods(Material.GOLDEN_APPLE, 4, 900), new Goods(Material.ARROW, 64, 150),
        new Goods(Material.TNT, 16, 1200), new Goods(Material.OBSIDIAN, 16, 500));

    public void onEnable() {
        getDataFolder().mkdirs();
        file = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(file);
        itemKey = new NamespacedKey(this, "item");
        npcKey = new NamespacedKey(this, "npc");
        getServer().getPluginManager().registerEvents(this, this);
        extras = new Extras(this);
        getServer().getPluginManager().registerEvents(extras, this);
        Bukkit.getScheduler().runTaskTimer(this, this::spheres, 20, 40);
    }

    void save() {
        try { data.save(file); } catch (IOException e) { getLogger().severe(e.getMessage()); }
    }
    long bal(UUID u) { return data.getLong("money." + u, 1000); }
    void add(UUID u, long n) { data.set("money." + u, bal(u) + n); save(); }
    boolean take(Player p, long n) {
        if (bal(p.getUniqueId()) < n) { p.sendMessage("§cНе хватает монет"); return false; }
        add(p.getUniqueId(), -n);
        return true;
    }
    int rank(Player p) { return p.hasPermission("skyforge.admin") ? 6 : data.getInt("rank." + p.getUniqueId()); }
    static long num(String s) {
        try { long n = Long.parseLong(s); return n > 0 && n <= 1_000_000_000L ? n : -1; }
        catch (NumberFormatException e) { return -1; }
    }
    private boolean ready(Player p, String what, int sec) {
        String k = p.getUniqueId() + what;
        long now = System.currentTimeMillis();
        if (cooldown.getOrDefault(k, 0L) > now) { p.sendMessage("§cПодожди: " + (cooldown.get(k) - now) / 1000 + " сек."); return false; }
        cooldown.put(k, now + sec * 1000L);
        return true;
    }
    void give(Player p, ItemStack i) {
        p.getInventory().addItem(i).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
    }

    ItemStack custom(String id) {
        Material m; String name;
        switch (id) {
            case "speed" -> { m = Material.HEART_OF_THE_SEA; name = "§bСфера ветра"; }
            case "power" -> { m = Material.MAGMA_CREAM; name = "§cСфера ярости"; }
            case "life" -> { m = Material.SLIME_BALL; name = "§aСфера жизни"; }
            case "guard" -> { m = Material.ENDER_EYE; name = "§9Сфера стража"; }
            case "drill" -> { m = Material.NETHERITE_PICKAXE; name = "§6Бур 3x3"; }
            case "pick" -> { m = Material.NETHERITE_PICKAXE; name = "§dКирка шахтёра X"; }
            case "pvpwand" -> { m = Material.GOLDEN_HOE; name = "§cМотыга PvP-зон"; }
            case "wand" -> { m = Material.GOLDEN_SHOVEL; name = "§eЛопата региона"; }
            case "blade" -> { m = Material.NETHERITE_SWORD; name = "§4Клинок кузни"; }
            default -> { return null; }
        }
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.setDisplayName(name);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, id);
        i.setItemMeta(meta);
        if (id.equals("pick")) { i.addUnsafeEnchantment(Enchantment.EFFICIENCY, 10); i.addUnsafeEnchantment(Enchantment.UNBREAKING, 5); }
        if (id.equals("blade")) i.addUnsafeEnchantment(Enchantment.SHARPNESS, 7);
        return i;
    }
    String idOf(ItemStack i) {
        if (i == null || !i.hasItemMeta()) return "";
        return i.getItemMeta().getPersistentDataContainer().getOrDefault(itemKey, PersistentDataType.STRING, "");
    }
    private void spheres() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            PotionEffectType t = switch (idOf(p.getInventory().getItemInOffHand())) {
                case "speed" -> PotionEffectType.SPEED;
                case "power" -> PotionEffectType.STRENGTH;
                case "life" -> PotionEffectType.REGENERATION;
                case "guard" -> PotionEffectType.RESISTANCE;
                default -> null;
            };
            if (t != null) p.addPotionEffect(new PotionEffect(t, 100, 1));
        }
    }

    private ItemStack label(ItemStack src, String text) {
        ItemStack i = src.clone();
        ItemMeta m = i.getItemMeta();
        m.setLore(List.of(text));
        i.setItemMeta(m);
        return i;
    }
    private void openShop(Player p) {
        Menu m = new Menu("shop", "Магазин");
        for (int i = 0; i < shop.size(); i++) {
            Goods g = shop.get(i);
            m.inv.setItem(i, label(new ItemStack(g.m(), g.amount()), "§eЛКМ купить: " + g.buy() + " | ПКМ продать: " + g.buy() / 4));
        }
        p.openInventory(m.inv);
    }
    private void openAh(Player p) {
        Menu m = new Menu("ah", "Аукцион");
        var s = data.getConfigurationSection("ah");
        int slot = 0;
        if (s != null) for (String id : s.getKeys(false)) {
            if (slot >= 54) break;
            m.ids.put(slot, id);
            m.inv.setItem(slot++, label(s.getItemStack(id + ".item"), "§eЦена: " + s.getLong(id + ".price") + " (свой лот: клик снимает)"));
        }
        p.openInventory(m.inv);
    }

    @EventHandler public void click(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != m.inv) return;
        if (m.type.equals("shop") && e.getSlot() < shop.size()) {
            Goods g = shop.get(e.getSlot());
            ItemStack plain = new ItemStack(g.m(), g.amount());
            if (e.getClick() == ClickType.LEFT) {
                if (take(p, g.buy())) give(p, plain);
            } else if (e.getClick() == ClickType.RIGHT) {
                if (p.getInventory().containsAtLeast(new ItemStack(g.m()), g.amount())) {
                    p.getInventory().removeItem(plain);
                    add(p.getUniqueId(), g.buy() / 4);
                } else p.sendMessage("§cНечего продавать");
            }
        } else if (m.type.equals("ah") && m.ids.containsKey(e.getSlot())) {
            String k = "ah." + m.ids.get(e.getSlot());
            if (!data.contains(k)) { openAh(p); return; }
            if (p.getInventory().firstEmpty() < 0) { p.sendMessage("§cИнвентарь полон"); return; }
            UUID seller = UUID.fromString(data.getString(k + ".seller"));
            ItemStack item = data.getItemStack(k + ".item");
            if (!seller.equals(p.getUniqueId())) {
                long price = data.getLong(k + ".price");
                if (!take(p, price)) return;
                add(seller, price);
            }
            data.set(k, null);
            save();
            give(p, item);
            openAh(p);
        }
    }
    @EventHandler public void drag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler public void join(PlayerJoinEvent e) {
        prefix(e.getPlayer());
        for (UUID u : vanished) {
            Player v = Bukkit.getPlayer(u);
            if (v != null) e.getPlayer().hidePlayer(this, v);
        }
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        vanished.remove(e.getPlayer().getUniqueId());
        for (Player o : Bukkit.getOnlinePlayers()) o.showPlayer(this, e.getPlayer());
    }
    @EventHandler public void npcClick(PlayerInteractEntityEvent e) {
        String t = e.getRightClicked().getPersistentDataContainer().get(npcKey, PersistentDataType.STRING);
        if (t == null) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (t.equals("shop")) openShop(e.getPlayer());
        else if (t.equals("ah")) openAh(e.getPlayer());
        else if (t.equals("killer")) extras.openBounty(e.getPlayer());
        else if (t.equals("quest")) extras.show(e.getPlayer());
        else e.getPlayer().sendMessage("§6Казино: /casino <ставка>");
    }
    @EventHandler public void npcDamage(EntityDamageEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(npcKey, PersistentDataType.STRING)) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH) public void drill(BlockBreakEvent e) {
        Player p = e.getPlayer();
        ItemStack tool = p.getInventory().getItemInMainHand();
        if (!idOf(tool).equals("drill")) return;
        boolean flat = Math.abs(p.getLocation().getPitch()) > 45;
        boolean alongX = Math.abs(p.getLocation().getDirection().getX()) > Math.abs(p.getLocation().getDirection().getZ());
        for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) {
            Block x = e.getBlock().getRelative(flat || !alongX ? a : 0, flat ? 0 : b, flat ? b : alongX ? a : 0);
            if (!x.equals(e.getBlock()) && extras.canBuild(p, x) && !x.getLocation().equals(data.getLocation("case")) && x.getType().getHardness() >= 0 && x.isPreferredTool(tool)) x.breakNaturally(tool);
        }
    }

    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Только для игроков"); return true; }
        UUID u = p.getUniqueId();
        String c = cmd.getName();
        boolean admin = p.hasPermission("skyforge.admin");
        if (List.of("setnpc", "setcase", "kantik", "setspawn", "vanish", "rank", "items", "money", "npc").contains(c) && !admin) {
            p.sendMessage("§cТолько для админа"); return true;
        }
        if (c.equals("setnpc")) c = "npc";
        if (c.equals("npc") && !admin) return true;
        if (extras.command(p, c, a)) return true;
        switch (c) {
            case "help" -> p.sendMessage("§6/spawn /rtp /sethome /home /tpa /tpaccept /tpdeny /balance /pay /shop /ah [sell цена] /casino /kit /donate /dshop /bounty /rgg /rg /quest /fly /heal /feed" + (admin ? "\n§cАдмин: /setspawn /vanish /rank /items /money /pvpzone /kantik /setcase /npc" : ""));
            case "spawn" -> p.teleport(data.getLocation("spawn", p.getWorld().getSpawnLocation()));
            case "setspawn" -> { data.set("spawn", p.getLocation()); save(); p.sendMessage("§aСпавн задан"); }
            case "rtp" -> {
                if (p.getWorld().getEnvironment() != World.Environment.NORMAL) { p.sendMessage("§cТолько в обычном мире"); break; }
                if (!ready(p, c, 60)) break;
                var r = ThreadLocalRandom.current();
                int x = r.nextInt(-3000, 3000), z = r.nextInt(-3000, 3000);
                p.teleport(new Location(p.getWorld(), x + .5, p.getWorld().getHighestBlockYAt(x, z) + 2, z + .5));
            }
            case "tpa" -> {
                Player t = a.length > 0 ? Bukkit.getPlayerExact(a[0]) : null;
                if (t == null || t == p) { p.sendMessage("§c/tpa <игрок>"); break; }
                tpa.put(t.getUniqueId(), u);
                t.sendMessage("§e" + p.getName() + " хочет к тебе: /tpaccept или /tpdeny");
                p.sendMessage("§aЗапрос отправлен");
            }
            case "tpaccept", "tpdeny" -> {
                UUID from = tpa.remove(u);
                Player t = from == null ? null : Bukkit.getPlayer(from);
                if (t == null) p.sendMessage("§cЗапросов нет");
                else if (c.equals("tpaccept")) t.teleport(p);
                else t.sendMessage("§cЗапрос отклонён");
            }
            case "pay" -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[0]) : null;
                long n = a.length > 1 ? num(a[1]) : -1;
                if (t == null || t == p || n < 0) p.sendMessage("§c/pay <игрок> <сумма>");
                else if (take(p, n)) { add(t.getUniqueId(), n); t.sendMessage("§aПолучено: " + n); }
            }
            case "donate" -> {
                for (int i = 6; i > 0; i--) p.sendMessage("donat " + COLORS[i] + "[" + RANKS[i] + "] §f" + PRICES[i] + " рублей");
            }
            case "shop" -> openShop(p);
            case "ah" -> {
                if (a.length < 2 || !a[0].equalsIgnoreCase("sell")) { openAh(p); break; }
                long price = num(a[1]);
                ItemStack i = p.getInventory().getItemInMainHand();
                if (price < 0 || i.getType().isAir()) { p.sendMessage("§cВозьми предмет: /ah sell <цена>"); break; }
                var s = data.getConfigurationSection("ah");
                if (s != null && s.getKeys(false).size() >= 54) { p.sendMessage("§cАукцион заполнен"); break; }
                String k = "ah." + UUID.randomUUID();
                data.set(k + ".seller", u.toString());
                data.set(k + ".price", price);
                data.set(k + ".item", i.clone());
                save();
                p.getInventory().setItemInMainHand(null);
                p.sendMessage("§aЛот выставлен");
            }
            case "casino" -> {
                long n = a.length > 0 ? num(a[0]) : -1;
                if (n < 0) p.sendMessage("§c/casino <ставка игровых монет>");
                else if (take(p, n)) {
                    boolean win = ThreadLocalRandom.current().nextInt(100) < 45;
                    if (win) add(u, n * 2);
                    p.sendMessage(win ? "§aВыигрыш: " + n * 2 : "§cПроигрыш");
                }
            }
            case "kit" -> {
                int r = rank(p);
                String k = "kit." + u;
                if (System.currentTimeMillis() - data.getLong(k) < 86_400_000L) { p.sendMessage("§cНабор раз в сутки"); break; }
                data.set(k, System.currentTimeMillis()); save();
                give(p, new ItemStack(Material.COOKED_BEEF, 32));
                if (r >= 2) give(p, new ItemStack(Material.DIAMOND, 8));
                if (r >= 4) give(p, custom("pick"));
                if (r >= 6) give(p, custom("guard"));
            }
            case "fly" -> {
                if (rank(p) < 5) { p.sendMessage("§cНужен imperator"); break; }
                p.setAllowFlight(!p.getAllowFlight());
                p.sendMessage("§aПолёт: " + (p.getAllowFlight() ? "вкл" : "выкл"));
            }
            case "heal", "feed" -> {
                if (rank(p) < (c.equals("heal") ? 3 : 1)) { p.sendMessage("§cНужен донат " + (c.equals("heal") ? "killer" : "titan")); break; }
                if (!ready(p, c, 120)) break;
                if (c.equals("heal")) p.setHealth(p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue());
                p.setFoodLevel(20);
            }
            case "vanish" -> {
                boolean on = vanished.add(u);
                if (!on) vanished.remove(u);
                for (Player o : Bukkit.getOnlinePlayers()) if (o != p) { if (on) o.hidePlayer(this, p); else o.showPlayer(this, p); }
                p.sendMessage("§7Ваниш: " + (on ? "вкл" : "выкл"));
            }
            case "rank" -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[0]) : null;
                int r = a.length > 1 ? Arrays.asList(RANKS).indexOf(a[1].toLowerCase()) : -1;
                if (t == null || r < 0) p.sendMessage("§c/rank <игрок> <player|titan|villager|killer|magister|imperator|dragon>");
                else { data.set("rank." + t.getUniqueId(), r); save(); prefix(t); t.sendMessage("§6Твой донат: " + RANKS[r]); }
            }
            case "items" -> {
                ItemStack i = a.length > 0 ? custom(a[0]) : null;
                if (i == null) p.sendMessage("§e/items speed|power|life|guard|drill|pick|blade");
                else give(p, i);
            }
            case "money" -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[0]) : null;
                long n = a.length > 1 ? num(a[1]) : -1;
                if (t == null || n < 0) p.sendMessage("§c/money <игрок> <сумма>");
                else add(t.getUniqueId(), n);
            }
            case "npc" -> {
                String t = a.length > 0 ? a[0] : "";
                if (!List.of("shop", "ah", "casino", "killer", "quest").contains(t)) { p.sendMessage("§c/npc shop|ah|casino|killer|quest"); break; }
                Villager v = p.getWorld().spawn(p.getLocation(), Villager.class);
                v.setAI(false);
                v.setRemoveWhenFarAway(false);
                v.setCustomName("§6" + t.toUpperCase());
                v.setCustomNameVisible(true);
                v.getPersistentDataContainer().set(npcKey, PersistentDataType.STRING, t);
            }
        }
        return true;
    }
}
