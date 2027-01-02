package com.minigamecombat;

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import com.hub.api.CombatRule;
import com.hub.api.CombatRules;
import com.hub.session.GameSession;
import com.hub.session.PlayerSessions;
import com.hub.session.SessionState;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.event.player.PlayerItemCooldownEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.keys.tags.DamageTypeTagKeys;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Egg;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;

public final class MiniGameCombatPlugin extends JavaPlugin implements CombatRules.Engine, Listener {
    private static final double BASE_PUSH = (double) 0.4F;
    private static final int REGEN_INTERVAL = 80;
    // 1.8.8 EntityLiving 的完整受伤计时。前半段由原生 hurtServer 判重并计算差额。
    private static final int HURT_DURATION = 20;
    private static final StackWalker STACK = StackWalker.getInstance();

    // 等待复活的玩家仍属原局，继续跟踪到恢复参战或摘链。
    private final Set<UUID> tracked = new HashSet<>();
    private LegacySwords swords;
    private CombatTrace trace;
    private final Map<UUID, Active> participants = new HashMap<>();
    private final Map<GameSession, String> projectileTokens = new WeakHashMap<>();
    private LaunchOrigin launchOrigin;
    private NamespacedKey attackSpeed;
    private static final NamespacedKey WEAPON = NamespacedKey.minecraft("base_attack_damage");
    private static final NamespacedKey STRENGTH = NamespacedKey.minecraft("effect.strength");
    private static final NamespacedKey WEAKNESS = NamespacedKey.minecraft("effect.weakness");
    private NamespacedKey meleeDamage;
    private NamespacedKey projectileSession;

    private static final class Active {
        private final GameSession session;
        private final ItemStack offhand;
        private final int saturatedRate;
        private final int unsaturatedRate;
        private final int hurtDuration;
        private Material heldType;
        private double lastDamage = Double.NaN;
        private int pearlTick = -1;

        Active(GameSession session, Player player) {
            this.session = session;
            this.offhand = player.getInventory().getItemInOffHand().clone();
            this.saturatedRate = player.getSaturatedRegenRate();
            this.unsaturatedRate = player.getUnsaturatedRegenRate();
            this.hurtDuration = player.getMaximumNoDamageTicks();
        }
    }

    @Override
    public void onEnable() {
        attackSpeed = new NamespacedKey(this, "attack-speed");
        meleeDamage = new NamespacedKey(this, "melee-damage");
        projectileSession = new NamespacedKey(this, "projectile-session");
        swords = new LegacySwords(this);
        trace = new CombatTrace(this, this::active);
        getCommand("combatdebug").setExecutor(trace);
        launchOrigin = new LaunchOrigin();
        CombatRules.register(this);
        Bukkit.getOnlinePlayers().forEach(this::refresh);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
    }

    @Override
    public void onDisable() {
        if (trace != null) {
            trace.stop("插件卸载");
        }
        CombatRules.unregister(this);
        Bukkit.getOnlinePlayers().forEach(this::disable);
        tracked.clear();
        participants.clear();
        projectileTokens.clear();
    }

    @Override
    public boolean supports(CombatRule rule) {
        return rule == CombatRule.LEGACY_1_8;
    }

    @Override
    public void refresh(Player player) {
        UUID id = player.getUniqueId();
        GameSession session = PlayerSessions.sessionOf(id);
        if (session == null || session.state() != SessionState.RUNNING || !supports(session.combatRule())) {
            tracked.remove(id);
            disable(player);
            return;
        }
        tracked.add(id);
        if (!session.isCombatant(player)) {
            disable(player);
            return;
        }
        Active previous = participants.get(id);
        if (previous == null || previous.session != session) {
            disable(player);
            enable(player, session);
        }
        syncMelee(player, participants.get(id), false);
    }

    // 必须在服务端比较无敌帧的 lastHurt 之前生效，木剑切石剑的 +1 差值才能通过预判。
    private void syncMelee(Player player, Active member, boolean attacking) {
        ItemStack item = player.getInventory().getItemInMainHand();
        Material type = item.getType();
        if (LegacySwords.supported(type)) {
            swords.prepare(item);
        }
        var attack = player.getAttribute(Attribute.ATTACK_DAMAGE);
        if (attack == null || !attacking && member.heldType == type && member.lastDamage == attack.getValue()) {
            return;
        }
        // 取尚未被属性下限截断的固定加值。比如虚弱 II 会将木剑的原生伤害截为 0，
        // 从 getValue() 反推不出原武器伤害。保留外部插件的加成和原生属性乘区。
        double vanilla = attack.getBaseValue();
        double legacy = vanilla;
        double applied = 0;
        for (AttributeModifier modifier : attack.getModifiers()) {
            if (modifier.getOperation() != AttributeModifier.Operation.ADD_NUMBER) {
                continue;
            }
            NamespacedKey key = modifier.getKey();
            double amount = modifier.getAmount();
            if (key.equals(meleeDamage)) {
                applied = amount;
                continue;
            }
            vanilla += amount;
            if (!key.equals(STRENGTH) && !key.equals(WEAKNESS)) {
                legacy += key.equals(WEAPON) ? legacyBonus(type, amount) : amount;
            }
        }
        var strength = player.getPotionEffect(PotionEffectType.STRENGTH);
        var weakness = player.getPotionEffect(PotionEffectType.WEAKNESS);
        double target = LegacyDamage.withEffects(legacy, strength == null ? 0 : strength.getAmplifier() + 1,
                weakness == null ? 0 : weakness.getAmplifier() + 1);
        double delta = target - vanilla;
        if (delta != applied) {
            attack.removeModifier(meleeDamage);
            if (delta != 0) {
                attack.addTransientModifier(new AttributeModifier(meleeDamage, delta, AttributeModifier.Operation.ADD_NUMBER));
            }
        }
        member.lastDamage = attack.getValue();
        member.heldType = type;
    }

    // ItemSword、ItemAxe、ItemPickaxe、ItemSpade 的 1.8.8 物品加值，不含玩家基础攻击。
    private static double legacyBonus(Material type, double vanilla) {
        return switch (type) {
            case DIAMOND_SWORD -> 7;
            case IRON_SWORD, DIAMOND_AXE -> 6;
            case STONE_SWORD, IRON_AXE, DIAMOND_PICKAXE -> 5;
            case WOODEN_SWORD, GOLDEN_SWORD, STONE_AXE, IRON_PICKAXE, DIAMOND_SHOVEL -> 4;
            case WOODEN_AXE, GOLDEN_AXE, STONE_PICKAXE, IRON_SHOVEL -> 3;
            case WOODEN_PICKAXE, GOLDEN_PICKAXE, STONE_SHOVEL -> 2;
            case WOODEN_SHOVEL, GOLDEN_SHOVEL -> 1;
            default -> vanilla;
        };
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPreAttack(PrePlayerAttackEntityEvent event) {
        if (event.willAttack() && active(event.getPlayer()) != null) {
            syncMelee(event.getPlayer(), participants.get(event.getPlayer().getUniqueId()), true);
        }
    }

    private void enable(Player player, GameSession session) {
        var speed = player.getAttribute(Attribute.ATTACK_SPEED);
        if (speed != null) {
            speed.addTransientModifier(new AttributeModifier(attackSpeed, 1024, AttributeModifier.Operation.ADD_NUMBER));
        }
        participants.put(player.getUniqueId(), new Active(session, player));
        player.setMaximumNoDamageTicks(HURT_DURATION);
        // 让原生 FoodData 继续负责自然回血开关、饥饿门槛和计时。仅取消回血事件
        // 仍会触发 26.2 的饱和消耗，再另起计时器就会重复扣除。
        player.setSaturatedRegenRate(REGEN_INTERVAL);
        player.setUnsaturatedRegenRate(REGEN_INTERVAL);
        player.getInventory().setItemInOffHand(ItemStack.empty());
    }

    private void disable(Player player) {
        Active previous = participants.remove(player.getUniqueId());
        if (previous == null) {
            return;
        }
        player.setSaturatedRegenRate(previous.saturatedRate);
        player.setUnsaturatedRegenRate(previous.unsaturatedRate);
        player.setMaximumNoDamageTicks(previous.hurtDuration);
        var speed = player.getAttribute(Attribute.ATTACK_SPEED);
        if (speed != null) {
            speed.removeModifier(attackSpeed);
        }
        var damage = player.getAttribute(Attribute.ATTACK_DAMAGE);
        if (damage != null) {
            damage.removeModifier(meleeDamage);
        }
        swords.restoreInventory(player);
        if (!previous.offhand.isEmpty()) {
            if (player.getInventory().getItemInOffHand().isEmpty()) {
                player.getInventory().setItemInOffHand(previous.offhand);
            } else {
                player.getInventory().addItem(previous.offhand).values()
                        .forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
            }
        }
    }

    private GameSession active(Player player) {
        Active member = participants.get(player.getUniqueId());
        return member != null && member.session.isCombatant(player) ? member.session : null;
    }

    private Player attacker(Entity entity) {
        if (entity instanceof Player player) {
            return player;
        }
        return entity instanceof Projectile p && p.getShooter() instanceof Player player ? player : null;
    }

    private String token(GameSession session) {
        return projectileTokens.computeIfAbsent(session, key -> UUID.randomUUID().toString());
    }

    private boolean from(GameSession session, Projectile projectile) {
        return token(session).equals(projectile.getPersistentDataContainer()
                .get(projectileSession, PersistentDataType.STRING));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBow(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player player && active(player) != null
                && event.getBow() != null && event.getBow().getType() == Material.BOW
                && event.getProjectile() instanceof Arrow arrow) {
            launch(player, arrow, 3.0F * event.getForce());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onThrow(PlayerLaunchProjectileEvent event) {
        Projectile projectile = event.getProjectile();
        if ((projectile instanceof Snowball || projectile instanceof EnderPearl || projectile instanceof Egg)
                && active(event.getPlayer()) != null) {
            launch(event.getPlayer(), projectile, 1.5F);
            if (projectile instanceof EnderPearl) {
                participants.get(event.getPlayer().getUniqueId()).pearlTick = Bukkit.getCurrentTick();
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCooldown(PlayerItemCooldownEvent event) {
        if (event.getType() == Material.ENDER_PEARL && event.getCooldown() == 20 && active(event.getPlayer()) != null
                && participants.get(event.getPlayer().getUniqueId()).pearlTick == Bukkit.getCurrentTick()) {
            event.setCancelled(true);
        }
    }

    // 1.8.8 的 EntityArrow / EntityProjectile 从眼睛偏侧下方出手，逐轴做高斯扰动，
    // 不叠加投手的移动速度。只改玩家从物品发出的弹道，不改游戏脚本创建的弹道。
    private void launch(Player shooter, Projectile projectile, float speed) {
        var eye = shooter.getEyeLocation();
        double yaw = Math.toRadians(eye.getYaw());
        var origin = eye.clone().subtract(Math.cos(yaw) * 0.16F, 0.1F, Math.sin(yaw) * 0.16F);
        launchOrigin.moveBeforeSpawn(projectile, origin);
        var random = ThreadLocalRandom.current();
        Vector spread = new Vector(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
        projectile.setVelocity(eye.getDirection().normalize().add(spread.multiply(0.0075F)).multiply(speed));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player player) {
            GameSession session = active(player);
            if (session != null) {
                event.getEntity().getPersistentDataContainer().set(projectileSession, PersistentDataType.STRING,
                        token(session));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        GameSession session = active(victim);
        if (session == null) {
            return;
        }
        if (event instanceof EntityDamageByEntityEvent by) {
            Player attacker = attacker(by.getDamager());
            if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK
                    || attacker != null && session != active(attacker)
                    || by.getDamager() instanceof Projectile projectile && attacker != null
                    && !from(session, projectile)) {
                event.setCancelled(true);
                return;
            }
            if (by.getDamager() instanceof Player player
                    && event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
                restoreLegacyMeleeDamage(by, player);
            }
        }
        applyLegacyArmor(event, victim);
    }

    // 1.8 的鱼钩先尝试一次零伤害命中，通过后才挂住。26.2 直接挂住，
    // 因而须走一次正常的伤害管线，让队友、观战、出生保护与无敌帧有机会拒绝。
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHook(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof FishHook hook) || !(event.getHitEntity() instanceof Player victim)
                || !(hook.getShooter() instanceof Player shooter)) {
            return;
        }
        GameSession session = active(shooter);
        if (session == null && !hook.getPersistentDataContainer().has(projectileSession)) {
            return;
        }
        if (session == null || active(victim) != session || !from(session, hook)
                || victim.getNoDamageTicks() > victim.getMaximumNoDamageTicks() / 2) {
            event.setCancelled(true);
            return;
        }
        victim.damage(0, DamageSource.builder(DamageType.THROWN)
                .withCausingEntity(shooter).withDirectEntity(hook).build());
        if (victim.getNoDamageTicks() < victim.getMaximumNoDamageTicks()) {
            event.setCancelled(true);
        }
    }

    // LivingEntity.hurtServer 在基础伤害和格挡量均为 0 时直接返回，不派发击退。
    // 等候会话裁决完成，只补旧服的无敌帧和可取消的冲量，不制造微量掉血。
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onZeroImpact(EntityDamageByEntityEvent event) {
        if (event.getDamage() != 0 || event.getFinalDamage() != 0
                || !(event.getEntity() instanceof Player victim)
                || !(event.getDamager() instanceof Projectile projectile)
                || !(projectile instanceof Egg || projectile instanceof Snowball
                || projectile instanceof EnderPearl || projectile instanceof FishHook)
                || !(projectile.getShooter() instanceof Player shooter) || shooter == victim) {
            return;
        }
        GameSession session = active(victim);
        if (session == null || active(shooter) != session || !from(session, projectile)
                || victim.getNoDamageTicks() > victim.getMaximumNoDamageTicks() / 2) {
            return;
        }
        victim.setLastDamage(0);
        victim.setNoDamageTicks(victim.getMaximumNoDamageTicks());
        victim.playHurtAnimation(victim.getHurtDirection());
        var push = new EntityPushedByEntityAttackEvent(victim, EntityKnockbackEvent.Cause.ENTITY_ATTACK,
                projectile, new Vector());
        if (push.callEvent() && active(victim) == session) {
            victim.setVelocity(victim.getVelocity().add(push.getKnockback()));
        }
    }

    private static void restoreLegacyMeleeDamage(EntityDamageByEntityEvent event, Player attacker) {
        ItemStack weapon = attacker.getInventory().getItemInMainHand();
        int sharpness = weapon.getEnchantmentLevel(Enchantment.SHARPNESS);
        double delta = sharpness == 0 ? 0 : sharpness * 1.25 - (0.5 + sharpness * 0.5);
        var attack = attacker.getAttribute(Attribute.ATTACK_DAMAGE);
        if (attack == null) {
            return;
        }
        double base = attack.getValue();
        // 1.8 允许疾跑中下落暴击，且附魔伤害在暴击乘数之后加入。
        if (!event.isCritical() && attacker.getFallDistance() > 0 && !attacker.isOnGround()
                && !attacker.isInWater() && !attacker.isClimbing() && !attacker.isInsideVehicle()
                && !attacker.hasPotionEffect(PotionEffectType.BLINDNESS)) {
            delta += base * 0.5;
        }
        if (delta != 0) {
            event.setDamage(Math.max(0, event.getDamage() + delta));
        }
    }

    @SuppressWarnings("removal")
    private void applyLegacyArmor(EntityDamageEvent event, Player victim) {
        var armor = victim.getAttribute(Attribute.ARMOR);
        double incoming = event.getDamage();
        // 26.2 以 BASE + BLOCKING 等计算 lastHurt。旧服先比较未格挡的伤害，再对差值格挡。
        // 将旧剑的格挡归入同一条减伤计算，让无敌帧继续使用原始值，不改全局受伤计时器。
        boolean guard = event.isApplicable(DamageModifier.BLOCKING) && event.getDamage(DamageModifier.BLOCKING) < 0
                && event.isApplicable(DamageModifier.ARMOR) && swords.marked(victim.getActiveItem());
        if (guard) {
            event.setDamage(DamageModifier.BLOCKING, 0);
        }
        for (DamageModifier modifier : PRE_ARMOR) {
            if (event.isApplicable(modifier)) {
                incoming += event.getDamage(modifier);
            }
        }
        // 只在原事件实际适用护甲/附魔时替换相应一项，保留摔落等绕过护甲的来源。
        if (armor != null && event.isApplicable(DamageModifier.ARMOR)
                && (guard || event.getDamage(DamageModifier.ARMOR) < 0)) {
            double blocked = guard ? LegacyDamage.block(incoming) : 0;
            double absorbed = blocked + LegacyDamage.armor(incoming - blocked, armor.getValue());
            event.setDamage(DamageModifier.ARMOR, -absorbed);
            incoming -= absorbed;
        }
        // setDamage(modifier, value) 不会重算后续修正项。抗性和附魔要基于已经更正的
        // 护甲减伤量计算。原生判定为绕过抗性/附魔的来源仍然跳过相应步骤。
        if (event.isApplicable(DamageModifier.RESISTANCE)) {
            var effect = victim.getPotionEffect(PotionEffectType.RESISTANCE);
            if (effect != null && event.getDamage(DamageModifier.RESISTANCE) < 0) {
                event.setDamage(DamageModifier.RESISTANCE,
                        -LegacyDamage.resistance(incoming, effect.getAmplifier() + 1));
            }
            incoming += event.getDamage(DamageModifier.RESISTANCE);
        }
        if (event.isApplicable(DamageModifier.MAGIC) && event.getDamage(DamageModifier.MAGIC) < 0) {
            int points = protectionPoints(victim, event.getDamageSource().getDamageType());
            if (points > 0) {
                int reduction = LegacyDamage.rolledProtection(points, ThreadLocalRandom.current());
                event.setDamage(DamageModifier.MAGIC, -LegacyDamage.armor(incoming, reduction));
            }
            incoming += event.getDamage(DamageModifier.MAGIC);
        }
        if (event.isApplicable(DamageModifier.ABSORPTION) && victim.getAbsorptionAmount() > 0) {
            event.setDamage(DamageModifier.ABSORPTION, -Math.min(Math.max(0, incoming), victim.getAbsorptionAmount()));
        }
    }

    private static int protectionPoints(Player victim, DamageType type) {
        // 用实际伤害类型区分火球直击、爆炸和燃烧。Bukkit 的 DamageCause 可能同为 CUSTOM。
        var damage = RegistryKey.DAMAGE_TYPE.typedKey(type.key());
        boolean fire = Registry.DAMAGE_TYPE.getTag(DamageTypeTagKeys.IS_FIRE).contains(damage);
        boolean fall = Registry.DAMAGE_TYPE.getTag(DamageTypeTagKeys.IS_FALL).contains(damage);
        boolean blast = Registry.DAMAGE_TYPE.getTag(DamageTypeTagKeys.IS_EXPLOSION).contains(damage);
        boolean projectile = Registry.DAMAGE_TYPE.getTag(DamageTypeTagKeys.IS_PROJECTILE).contains(damage);
        int points = 0;
        for (ItemStack item : victim.getInventory().getArmorContents()) {
            if (item == null || item.isEmpty()) {
                continue;
            }
            points += LegacyDamage.Protection.GENERAL.points(item.getEnchantmentLevel(Enchantment.PROTECTION));
            if (fire) {
                points += LegacyDamage.Protection.FIRE.points(item.getEnchantmentLevel(Enchantment.FIRE_PROTECTION));
            }
            if (fall) {
                points += LegacyDamage.Protection.FALL.points(item.getEnchantmentLevel(Enchantment.FEATHER_FALLING));
            }
            if (blast) {
                points += LegacyDamage.Protection.BLAST.points(item.getEnchantmentLevel(Enchantment.BLAST_PROTECTION));
            }
            if (projectile) {
                points += LegacyDamage.Protection.PROJECTILE.points(item.getEnchantmentLevel(Enchantment.PROJECTILE_PROTECTION));
            }
        }
        return points;
    }

    @SuppressWarnings("removal")
    private static final DamageModifier[] PRE_ARMOR = {
            DamageModifier.INVULNERABILITY_REDUCTION, DamageModifier.FREEZING,
            DamageModifier.HARD_HAT, DamageModifier.BLOCKING
    };

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onKnockback(EntityKnockbackEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        GameSession session = active(victim);
        if (session == null) {
            return;
        }
        // 现代 BLOCKS_ATTACKS 会在近战基础冲量之前额外触发一次盾牌推力，旧剑没有这一段。
        if (event.getCause() == EntityKnockbackEvent.Cause.SHIELD_BLOCK && swords.marked(victim.getActiveItem())) {
            event.setCancelled(true);
            return;
        }
        if (!(event instanceof EntityPushedByEntityAttackEvent pushed)
                || event.getCause() != EntityKnockbackEvent.Cause.ENTITY_ATTACK) {
            return;
        }
        Player source = attacker(pushed.getPushedBy());
        if (source == null || session != active(source)) {
            return;
        }
        if (source == pushed.getPushedBy() && STACK.walk(frames -> frames.anyMatch(f ->
                "net.minecraft.world.entity.player.Player".equals(f.getClassName())
                        && "causeExtraKnockback".equals(f.getMethodName())))) {
            // Paper 26.2 对额外冲量也调用基础击退函数，1.8 此处只叠加疾跑/附魔冲量。
            int level = source.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.KNOCKBACK)
                    + (source.isSprinting() ? 1 : 0);
            double yaw = Math.toRadians(source.getYaw());
            event.setKnockback(new Vector(-Math.sin(yaw) * level * 0.5, level > 0 ? 0.1 : 0,
                    Math.cos(yaw) * level * 0.5));
            return;
        }
        var resistance = victim.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (resistance != null && ThreadLocalRandom.current().nextDouble() < resistance.getValue()) {
            event.setCancelled(true);
            return;
        }
        Vector original = victim.getVelocity();
        Vector away = victim.getLocation().toVector().subtract(source.getLocation().toVector()).setY(0);
        if (away.lengthSquared() < 1.0e-5) {
            double yaw = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
            away.setX(Math.cos(yaw)).setZ(Math.sin(yaw));
        }
        away.normalize().multiply(BASE_PUSH).add(original.clone().multiply(0.5));
        away.setY(Math.min(BASE_PUSH, original.getY() * 0.5 + BASE_PUSH));
        // Paper 的值是速度增量。
        event.setKnockback(away.subtract(original));
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (active(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || active(player) == null) {
            return;
        }
        if (event.getClick() == ClickType.SWAP_OFFHAND
                || player.getInventory().equals(event.getClickedInventory()) && event.getSlot() == 40) {
            event.setCancelled(true);
        } else {
            swords.restore(event.getCurrentItem());
            swords.restore(event.getCursor());
            if (event.getHotbarButton() >= 0) {
                swords.restore(player.getInventory().getItem(event.getHotbarButton()));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(org.bukkit.event.player.PlayerDropItemEvent event) {
        swords.restore(event.getItemDrop().getItemStack());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        if (tracked.contains(event.getEntity().getUniqueId())) {
            event.getDrops().forEach(swords::restore);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && active(player) != null
                && event.getRawSlots().stream().anyMatch(slot ->
                player.getInventory().equals(event.getView().getInventory(slot))
                        && event.getView().convertSlot(slot) == 40)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND && active(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onRegain(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player player && active(player) != null
                && event.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED) {
            event.setAmount(1.0);
        }
    }

    /** 原服 spigot.yml 的四个参数。1.8 的 walk/sprint-exhaustion 实际用于跳跃。 */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onExhaustion(EntityExhaustionEvent event) {
        if (event.getEntity() instanceof Player player && active(player) != null) {
            switch (event.getExhaustionReason()) {
                case REGEN -> event.setExhaustion(3.0F);
                case ATTACK -> event.setExhaustion(0.3F);
                case JUMP -> event.setExhaustion(0.2F);
                case JUMP_SPRINT -> event.setExhaustion(0.8F);
                default -> { }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        tracked.remove(event.getPlayer().getUniqueId());
        disable(event.getPlayer());
    }

    private void tick() {
        for (UUID id : java.util.List.copyOf(tracked)) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                tracked.remove(id);
                participants.remove(id);
                continue;
            }
            CombatRules.refresh(player);
        }
    }
}
