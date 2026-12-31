package com.mobreacciones;

import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.particles.ParticleTypes;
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
    private int ticks;

    @Override
    public void onInitialize() {
        ServerLivingEntityEvents.AFTER_DEATH.register((victima, fuente) -> {
            if (victima instanceof Animal && fuente.getEntity() instanceof ServerPlayer p) {
                cambiarFama(p.getUUID(), -1);
                emoji(p.level(), victima, ParticleTypes.ANGRY_VILLAGER);
            }
        });

        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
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
            if (++ticks % 10 != 0) return;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p.isSpectator() || !p.isAlive()) continue;
                animales(p);
                esqueletos(p);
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
