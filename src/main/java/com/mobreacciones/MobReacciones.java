package com.mobreacciones;

import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

public class MobReacciones implements ModInitializer {
    // La fama va de -10 a 10 (se reinicia al cerrar el juego)
    private final Map<UUID, Integer> fama = new HashMap<>();
    private final Map<UUID, Long> ultimaComida = new HashMap<>();
    private final Map<UUID, AbstractSkeleton> perseguidor = new HashMap<>();
    private final Set<UUID> escapo = new HashSet<>();
    private final Map<UUID, Integer> rachaZombis = new HashMap<>();
    private final Map<UUID, Long> ultimoZombi = new HashMap<>();
    private int ticks;

    // Estampida: a dónde corre cada animal y hasta cuándo
    private record Huida(Animal animal, Vec3 destino, long hasta) {}
    private final Map<UUID, Huida> huidas = new HashMap<>();

    // Escondidas
    private static class Juego {
        boolean bebeBusca;          // true: el bebé busca al jugador
        ServerLevel level;
        long inicio;
        int total;
        final Map<Villager, Vec3> ninos = new HashMap<>();
    }
    private final Map<UUID, Juego> juegos = new HashMap<>();

    @Override
    public void onInitialize() {
        ServerLivingEntityEvents.AFTER_DEATH.register((victima, fuente) -> {
            if (victima instanceof Animal && fuente.getEntity() instanceof ServerPlayer p) {
                cambiarFama(p.getUUID(), -1);
                emoji(p.level(), victima, ParticleTypes.ANGRY_VILLAGER);
            }
            if (victima instanceof Zombie && fuente.getEntity() instanceof ServerPlayer p) {
                long ahora = p.level().getGameTime();
                // La racha se corta si pasan 15 segundos sin matar otro
                boolean sigue = ahora - ultimoZombi.getOrDefault(p.getUUID(), -1000L) <= 300;
                rachaZombis.put(p.getUUID(), sigue ? rachaZombis.getOrDefault(p.getUUID(), 0) + 1 : 1);
                ultimoZombi.put(p.getUUID(), ahora);
            }
        });

        ServerLivingEntityEvents.AFTER_DAMAGE.register((victima, fuente, base, recibido, bloqueado) -> {
            if (victima instanceof Animal a && !esDomado(a) && a.level() instanceof ServerLevel level) {
                asustarManada(level, a, fuente.getEntity());
            }
        });

        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!level.isClientSide() && hand == InteractionHand.MAIN_HAND
                    && player instanceof ServerPlayer sp
                    && entity instanceof Villager v && v.isBaby()
                    && clicNino(sp, v)) {
                return InteractionResult.SUCCESS;
            }
            if (!level.isClientSide() && entity instanceof Animal animal
                    && animal.isFood(player.getItemInHand(hand))) {
                long ahora = level.getGameTime();
                // Máximo un punto cada 5 segundos, para que no suba de golpe
                if (ahora - ultimaComida.getOrDefault(player.getUUID(), -100L) >= 100) {
                    ultimaComida.put(player.getUUID(), ahora);
                    cambiarFama(player.getUUID(), 1);
                }
            }
            return InteractionResult.PASS;
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            // Cada tick, para que la mirada no se corte
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (!p.isSpectator() && p.isAlive()) asombro(p);
            }
            if (++ticks % 10 != 0) return;
            estampidas();
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p.isSpectator() || !p.isAlive()) continue;
                animales(p);
                esqueletos(p);
                mascotas(p);
                aldeanos(p);
                zombis(p);
                if (ticks % 40 == 0) manadas(p);
                escondidas(p);
            }
        });
    }

    private void cambiarFama(UUID id, int cuanto) {
        fama.merge(id, cuanto, (a, b) -> Math.max(-10, Math.min(10, a + b)));
    }

    private void animales(ServerPlayer p) {
        int f = fama.getOrDefault(p.getUUID(), 0);
        if (Math.abs(f) < 3) return;
        ServerLevel level = p.level();
        for (Animal a : level.getEntitiesOfClass(Animal.class, p.getBoundingBox().inflate(8))) {
            // Las mascotas y caballos domados no huyen ni siguen por fama
            if (esDomado(a)) continue;
            if (f < 0) {
                Vec3 lejos = DefaultRandomPos.getPosAway(a, 12, 5, p.position());
                if (lejos != null) a.getNavigation().moveTo(lejos.x, lejos.y, lejos.z, 1.4);
                if (level.getRandom().nextInt(4) == 0) emoji(level, a, ParticleTypes.SPLASH);
            } else {
                a.getLookControl().setLookAt(p);
                if (a.distanceTo(p) > 3) a.getNavigation().moveTo(p, 1.1);
                if (level.getRandom().nextInt(10) == 0) emoji(level, a, ParticleTypes.HEART);
                // Regalo muy de vez en cuando
                if (level.getRandom().nextInt(600) == 0) {
                    a.spawnAtLocation(level, Items.WHEAT_SEEDS);
                    emoji(level, a, ParticleTypes.HAPPY_VILLAGER);
                }
            }
        }
    }

    private void manadas(ServerPlayer p) {
        ServerLevel level = p.level();
        int f = fama.getOrDefault(p.getUUID(), 0);
        for (Animal a : level.getEntitiesOfClass(Animal.class, p.getBoundingBox().inflate(32))) {
            if (esDomado(a) || a.isLeashed() || a.isPassenger() || huidas.containsKey(a.getUUID())) continue;
            // Si ya está reaccionando a tu fama, no lo molestamos
            if (Math.abs(f) >= 3 && a.distanceTo(p) <= 8) continue;
            double x = 0, y = 0, z = 0;
            int n = 0;
            for (Animal otro : level.getEntitiesOfClass(Animal.class, a.getBoundingBox().inflate(16))) {
                if (otro == a || otro.getType() != a.getType() || esDomado(otro)) continue;
                x += otro.getX(); y += otro.getY(); z += otro.getZ(); n++;
            }
            if (n == 0) continue;
            Vec3 centro = new Vec3(x / n, y / n, z / n);
            if (a.position().distanceTo(centro) > 4) a.getNavigation().moveTo(centro.x, centro.y, centro.z, 0.9);
        }
    }

    private void asustarManada(ServerLevel level, Animal victima, Entity atacante) {
        Vec3 peligro = atacante != null ? atacante.position() : victima.position();
        Vec3 destino = DefaultRandomPos.getPosAway(victima, 16, 5, peligro);
        if (destino == null) return;
        long hasta = level.getGameTime() + 100;
        for (Animal a : level.getEntitiesOfClass(Animal.class, victima.getBoundingBox().inflate(16))) {
            if (a.getType() != victima.getType() || esDomado(a)) continue;
            huidas.put(a.getUUID(), new Huida(a, destino, hasta));
            a.getNavigation().moveTo(destino.x, destino.y, destino.z, 1.5);
            emoji(level, a, ParticleTypes.SPLASH);
        }
    }

    private void estampidas() {
        huidas.values().removeIf(h -> !h.animal().isAlive() || h.animal().level().getGameTime() > h.hasta());
        for (Huida h : huidas.values()) {
            Vec3 d = h.destino();
            h.animal().getNavigation().moveTo(d.x, d.y, d.z, 1.5);
        }
    }

    private boolean impresiona(ServerPlayer p) {
        if (p.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return true;
        Item[] pro = { Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS,
                Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS };
        for (EquipmentSlot slot : new EquipmentSlot[] { EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET }) {
            for (Item item : pro) if (p.getItemBySlot(slot).is(item)) return true;
        }
        return false;
    }

    private void asombro(ServerPlayer p) {
        if (!impresiona(p)) return;
        if (fama.getOrDefault(p.getUUID(), 0) <= -3 && p.getMainHandItem().is(ItemTags.SWORDS)) return;
        ServerLevel level = p.level();
        Juego j = juegos.get(p.getUUID());
        for (Villager v : level.getEntitiesOfClass(Villager.class, p.getBoundingBox().inflate(10))) {
            if (v.isSleeping() || Aldeanos.OCUPADOS.contains(v.getUUID()) || (j != null && j.ninos.containsKey(v))) continue;
            v.getNavigation().stop();
            v.getLookControl().setLookAt(p, 30, 30);
            if (level.getRandom().nextInt(80) == 0) emoji(level, v, ParticleTypes.HAPPY_VILLAGER);
        }
    }

    // Devuelve true si el clic fue parte del juego
    private boolean clicNino(ServerPlayer p, Villager v) {
        ServerLevel level = p.level();
        Juego j = juegos.get(p.getUUID());
        ItemStack mano = p.getMainHandItem();
        if (j != null) {
            if (j.bebeBusca || !j.ninos.containsKey(v)) return false;
            j.ninos.remove(v);
            emoji(level, v, ParticleTypes.HEART);
            if (j.ninos.isEmpty()) {
                p.spawnAtLocation(level, new ItemStack(Items.EMERALD, j.total));
                decir(p, "¡Encontraste a todos! Toma tus esmeraldas.");
                juegos.remove(p.getUUID());
            } else {
                decir(p, "¡Encontrado! Faltan " + j.ninos.size());
            }
            return true;
        }
        boolean conEsmeralda = mano.is(Items.EMERALD);
        if (!conEsmeralda && !mano.isEmpty()) return false;
        j = new Juego();
        j.level = level;
        j.inicio = level.getGameTime();
        j.bebeBusca = conEsmeralda;
        if (conEsmeralda) {
            mano.consume(1, p);
            j.ninos.put(v, v.position());
            decir(p, "¡Escóndete! Cuento hasta 10...");
        } else {
            for (Villager n : level.getEntitiesOfClass(Villager.class, v.getBoundingBox().inflate(24))) {
                if (!n.isBaby()) continue;
                Vec3 sitio = DefaultRandomPos.getPosAway(n, 16, 5, p.position());
                j.ninos.put(n, sitio != null ? sitio : n.position());
            }
            decir(p, "¡Escondidas! Busca a " + j.ninos.size() + " y haz clic derecho en cada uno.");
        }
        j.total = j.ninos.size();
        juegos.put(p.getUUID(), j);
        return true;
    }

    private void escondidas(ServerPlayer p) {
        Juego j = juegos.get(p.getUUID());
        if (j == null) return;
        ServerLevel level = p.level();
        j.ninos.keySet().removeIf(n -> !n.isAlive());
        long pasado = level.getGameTime() - j.inicio;
        if (level != j.level || j.ninos.isEmpty() || (!j.bebeBusca && pasado > 3600)) {
            decir(p, "Se terminó el juego.");
            juegos.remove(p.getUUID());
            return;
        }
        for (Map.Entry<Villager, Vec3> e : j.ninos.entrySet()) {
            Villager n = e.getKey();
            if (!j.bebeBusca) {
                Vec3 s = e.getValue();
                if (n.position().distanceTo(s) > 1.5) n.getNavigation().moveTo(s.x, s.y, s.z, 0.7);
                else n.getNavigation().stop();
                continue;
            }
            if (pasado < 200) {
                n.getNavigation().stop();
                continue;
            }
            boolean teVe = n.distanceTo(p) < 12 && n.hasLineOfSight(p);
            if (teVe && n.distanceTo(p) < 2.5) {
                emoji(level, n, ParticleTypes.HEART);
                decir(p, "¡Te encontré!");
                juegos.remove(p.getUUID());
            } else if (pasado > 1400) {
                p.spawnAtLocation(level, new ItemStack(Items.EMERALD, 2));
                decir(p, "No te encontré... ¡ganaste!");
                juegos.remove(p.getUUID());
            } else if (teVe) {
                n.getNavigation().moveTo(p, 0.8);
            } else {
                if (n.position().distanceTo(e.getValue()) < 2 || n.getNavigation().isDone()) {
                    Vec3 otro = DefaultRandomPos.getPos(n, 12, 5);
                    if (otro != null) e.setValue(otro);
                }
                Vec3 s = e.getValue();
                n.getNavigation().moveTo(s.x, s.y, s.z, 0.7);
            }
        }
    }

    private void decir(ServerPlayer p, String texto) {
        p.sendSystemMessage(Component.literal(texto));
    }

    private boolean esDomado(Animal a) {
        return (a instanceof TamableAnimal t && t.isTame())
                || (a instanceof AbstractHorse h && h.isTamed());
    }

    private void mascotas(ServerPlayer p) {
        ServerLevel level = p.level();
        if (!level.isRainingAt(p.blockPosition())) return;
        for (TamableAnimal t : level.getEntitiesOfClass(TamableAnimal.class, p.getBoundingBox().inflate(16))) {
            // Las sentadas se quedan sentadas
            if (!t.isTame() || t.getOwner() != p || t.isOrderedToSit() || Mascotas.CON_ORDEN.contains(t.getUUID())) continue;
            if (t.distanceTo(p) > 1.5) t.getNavigation().moveTo(p, 1.2);
        }
    }

    private void aldeanos(ServerPlayer p) {
        int f = fama.getOrDefault(p.getUUID(), 0);
        boolean asustan = f <= -3 && p.getMainHandItem().is(ItemTags.SWORDS);
        if (f < 3 && !asustan) return;
        ServerLevel level = p.level();
        for (Villager v : level.getEntitiesOfClass(Villager.class, p.getBoundingBox().inflate(8))) {
            if (asustan) {
                Optional<GlobalPos> casa = v.getBrain().getMemory(MemoryModuleType.HOME);
                if (casa.isPresent() && casa.get().dimension() == level.dimension()) {
                    var c = casa.get().pos();
                    v.getNavigation().moveTo(c.getX(), c.getY(), c.getZ(), 0.8);
                } else {
                    Vec3 lejos = DefaultRandomPos.getPosAway(v, 12, 5, p.position());
                    if (lejos != null) v.getNavigation().moveTo(lejos.x, lejos.y, lejos.z, 0.8);
                }
                if (level.getRandom().nextInt(4) == 0) emoji(level, v, ParticleTypes.SPLASH);
            } else if (level.getRandom().nextInt(12) == 0) {
                v.getLookControl().setLookAt(p);
                emoji(level, v, ParticleTypes.HEART);
            }
        }
    }

    private void zombis(ServerPlayer p) {
        ServerLevel level = p.level();
        // Con 5 seguidos, retroceden durante 10 segundos
        if (rachaZombis.getOrDefault(p.getUUID(), 0) < 5
                || level.getGameTime() - ultimoZombi.getOrDefault(p.getUUID(), 0L) > 200) return;
        for (Zombie z : level.getEntitiesOfClass(Zombie.class, p.getBoundingBox().inflate(10))) {
            z.setTarget(null);
            Vec3 lejos = DefaultRandomPos.getPosAway(z, 10, 4, p.position());
            if (lejos != null) z.getNavigation().moveTo(lejos.x, lejos.y, lejos.z, 1.0);
        }
    }

    private void esqueletos(ServerPlayer p) {
        UUID id = p.getUUID();
        ServerLevel level = p.level();
        AbstractSkeleton viejo = perseguidor.get(id);
        if (viejo != null && (!viejo.isAlive() || viejo.level() != level || viejo.distanceTo(p) > 24)) {
            if (viejo.isAlive()) escapo.add(id);
            perseguidor.remove(id);
        }
        for (AbstractSkeleton s : level.getEntitiesOfClass(AbstractSkeleton.class, p.getBoundingBox().inflate(16))) {
            if (s.getTarget() != p) continue;
            if (escapo.remove(id)) refuerzo(level, s, p);
            perseguidor.put(id, s);
            break;
        }
    }

    private void refuerzo(ServerLevel level, AbstractSkeleton s, ServerPlayer p) {
        Entity nuevo = s.getType().create(level, EntitySpawnReason.REINFORCEMENT);
        if (!(nuevo instanceof Mob mob)) return;
        mob.setPos(s.getX(), s.getY(), s.getZ());
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(s.blockPosition()), EntitySpawnReason.REINFORCEMENT, null);
        mob.setTarget(p);
        level.addFreshEntity(mob);
        emoji(level, s, ParticleTypes.ANGRY_VILLAGER);
    }

    private void emoji(ServerLevel level, Entity e, SimpleParticleType tipo) {
        level.sendParticles(tipo, e.getX(), e.getY() + e.getBbHeight() + 0.3, e.getZ(), 3, 0.2, 0.1, 0.2, 0);
    }
}
