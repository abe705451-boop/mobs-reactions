package com.mobreacciones;

import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

public class Mascotas implements ModInitializer {
    public static final Set<UUID> CON_ORDEN = new HashSet<>();

    private static class Orden {
        ServerLevel level;
        Vec3 destino;
        boolean cama;
        boolean llego;
        long desde;
    }
    private static class Clic { BlockPos pos; long cuando; }
    private static class Oleada {
        ServerLevel level;
        TamableAnimal perro;
        ServerBossEvent barra;
        int numero;          // 0 = el perro trae el hueso
        long espera;
        final List<Mob> vivos = new ArrayList<>();
    }

    private final Map<TamableAnimal, Orden> ordenes = new HashMap<>();
    private final Map<UUID, Clic> clics = new HashMap<>();
    private final Map<UUID, Vec3> rondas = new HashMap<>();       // jugador -> centro
    private final Map<UUID, ServerLevel> nivelRonda = new HashMap<>();
    private final Map<UUID, Integer> durmiendo = new HashMap<>();
    private final Map<UUID, List<TamableAnimal>> enLaCama = new HashMap<>();
    private final Map<UUID, Oleada> oleadas = new HashMap<>();
    private int ticks;

    @Override
    public void onInitialize() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer p)
                    || p.isSpectator() || p.isShiftKeyDown() || !p.getMainHandItem().isEmpty()) {
                return InteractionResult.PASS;
            }
            BlockPos pos = hit.getBlockPos();
            BlockState estado = level.getBlockState(pos);
            // Puertas, palancas, cofres, etc. no dan órdenes
            if (estado.getBlock() instanceof DoorBlock || estado.getBlock() instanceof TrapDoorBlock
                    || estado.getBlock() instanceof FenceGateBlock || estado.getBlock() instanceof LeverBlock
                    || estado.getBlock() instanceof ButtonBlock || estado.getMenuProvider(level, pos) != null) {
                return InteractionResult.PASS;
            }
            long ahora = level.getGameTime();
            Clic antes = clics.get(p.getUUID());
            if (antes != null && antes.pos.equals(pos) && ahora - antes.cuando <= 10) {
                if (ahora - antes.cuando >= 2) {
                    clics.remove(p.getUUID());
                    dobleClic(p, pos);
                }
            } else {
                Clic c = new Clic();
                c.pos = pos.immutable();
                c.cuando = ahora;
                clics.put(p.getUUID(), c);
            }
            return InteractionResult.PASS;
        });

        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }

    private List<TamableAnimal> mascotas(ServerPlayer p, double radio) {
        return p.level().getEntitiesOfClass(TamableAnimal.class, p.getBoundingBox().inflate(radio),
                t -> t.isTame() && t.getOwner() == p && (!t.isOrderedToSit() || CON_ORDEN.contains(t.getUUID())));
    }

    private void dobleClic(ServerPlayer p, BlockPos pos) {
        UUID id = p.getUUID();
        if (rondas.remove(id) != null) {
            decir(p, "Tus mascotas vuelven contigo.");
            for (TamableAnimal t : mascotas(p, 64)) liberar(t);
            return;
        }
        rondas.put(id, Vec3.atBottomCenterOf(pos.above()));
        nivelRonda.put(id, p.level());
        for (TamableAnimal t : mascotas(p, 32)) {
            liberar(t);
            CON_ORDEN.add(t.getUUID());
        }
        decir(p, "Tus mascotas rondan por aquí (20 bloques). Doble clic para terminar.");
    }

    // Un solo clic: esperamos medio segundo por si llega el segundo
    private void irAlBloque(ServerPlayer p, BlockPos pos) {
        if (rondas.containsKey(p.getUUID())) return;
        boolean cama = p.level().getBlockState(pos).getBlock() instanceof BedBlock;
        for (TamableAnimal t : mascotas(p, 32)) {
            Orden o = new Orden();
            o.level = p.level();
            o.destino = Vec3.atBottomCenterOf(pos).add(0, cama ? 0.6 : 1, 0);
            o.cama = cama;
            o.desde = p.level().getGameTime();
            t.setOrderedToSit(false);
            t.setInSittingPose(false);
            CON_ORDEN.add(t.getUUID());
            ordenes.put(t, o);
        }
    }

    private void liberar(TamableAnimal t) {
        ordenes.remove(t);
        CON_ORDEN.remove(t.getUUID());
        t.setOrderedToSit(false);
        t.setInSittingPose(false);
    }

    private void tick(MinecraftServer server) {
        ticks++;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            Clic c = clics.get(p.getUUID());
            if (c != null && p.level().getGameTime() - c.cuando > 10) {
                clics.remove(p.getUUID());
                irAlBloque(p, c.pos);
            }
            dormir(p);
            if (ticks % 10 == 0) rondar(p);
        }
        if (ticks % 10 != 0) return;
        caminar();
        oleadas(server);
    }

    private void caminar() {
        Iterator<Map.Entry<TamableAnimal, Orden>> it = ordenes.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<TamableAnimal, Orden> e = it.next();
            TamableAnimal t = e.getKey();
            Orden o = e.getValue();
            // Si la paras con clic derecho, o desaparece, se termina la orden
            if (!t.isAlive() || t.level() != o.level || (o.llego && !t.isOrderedToSit())) {
                CON_ORDEN.remove(t.getUUID());
                it.remove();
                continue;
            }
            if (o.llego) continue;
            boolean cerca = t.position().distanceTo(o.destino) < 1.8;
            if (cerca || o.level.getGameTime() - o.desde > 300) {
                t.getNavigation().stop();
                if (cerca && o.cama) t.setPos(o.destino.x, o.destino.y, o.destino.z);
                t.setOrderedToSit(true);
                t.setInSittingPose(true);
                o.llego = true;
            } else {
                t.getNavigation().moveTo(o.destino.x, o.destino.y, o.destino.z, 1.2);
            }
        }
    }

    private void rondar(ServerPlayer p) {
        Vec3 centro = rondas.get(p.getUUID());
        ServerLevel level = p.level();
        if (centro == null || nivelRonda.get(p.getUUID()) != level) return;
        for (TamableAnimal t : level.getEntitiesOfClass(TamableAnimal.class,
                p.getBoundingBox().move(centro.subtract(p.position())).inflate(24),
                m -> m.isTame() && m.getOwner() == p && CON_ORDEN.contains(m.getUUID()))) {
            LivingEntity presa = t.getTarget();
            if (t.position().distanceTo(centro) > 20) {
                t.setTarget(null);
                t.getNavigation().moveTo(centro.x, centro.y, centro.z, 1.2);
                continue;
            }
            if (presa != null && presa.isAlive()) continue;
            // De vez en cuando sale a cazar una gallina
            if (ticks % 100 == 0 && level.getRandom().nextInt(4) == 0) {
                List<Mob> gallinas = level.getEntitiesOfClass(Mob.class, t.getBoundingBox().inflate(10),
                        g -> es(g, "chicken") && !g.isBaby() && g.position().distanceTo(centro) <= 20);
                if (!gallinas.isEmpty()) {
                    t.setTarget(gallinas.get(0));
                    continue;
                }
            }
            if (t.getNavigation().isDone() && level.getRandom().nextInt(4) == 0) {
                double x = centro.x + level.getRandom().nextInt(31) - 15;
                double z = centro.z + level.getRandom().nextInt(31) - 15;
                t.getNavigation().moveTo(x, centro.y, z, 1.0);
            }
        }
    }

    private void dormir(ServerPlayer p) {
        UUID id = p.getUUID();
        if (p.isSleeping()) {
            if (durmiendo.merge(id, 1, Integer::sum) == 1) {
                BlockPos cama = p.getSleepingPos().orElse(p.blockPosition());
                List<TamableAnimal> lista = mascotas(p, 12);
                lista.removeIf(t -> CON_ORDEN.contains(t.getUUID()));
                int i = 0;
                for (TamableAnimal t : lista) {
                    t.setPos(cama.getX() + 0.3 + 0.4 * (i++ % 2), cama.getY() + 0.6, cama.getZ() + 0.5);
                    t.getNavigation().stop();
                    t.setOrderedToSit(true);
                    t.setInSittingPose(true);
                }
                enLaCama.put(id, lista);
            }
            return;
        }
        Integer cuanto = durmiendo.remove(id);
        if (cuanto == null) return;
        List<TamableAnimal> lista = enLaCama.remove(id);
        if (lista == null) return;
        for (TamableAnimal t : lista) {
            t.setOrderedToSit(false);
            t.setInSittingPose(false);
        }
        if (cuanto < 95 || oleadas.containsKey(id) || p.level().getDifficulty() == Difficulty.PEACEFUL) return;
        for (TamableAnimal t : lista) {
            if (!es(t, "wolf")) continue;
            Oleada o = new Oleada();
            o.level = p.level();
            o.perro = t;
            o.espera = p.level().getGameTime() + 200;
            oleadas.put(id, o);
            break;
        }
    }

    private void oleadas(MinecraftServer server) {
        Iterator<Map.Entry<UUID, Oleada>> it = oleadas.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Oleada> e = it.next();
            Oleada o = e.getValue();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null || !p.isAlive() || p.level() != o.level) {
                terminar(o);
                it.remove();
                continue;
            }
            long ahora = o.level.getGameTime();
            if (o.numero == 0 && o.barra == null) {
                if (o.perro.distanceTo(p) > 2.5 && ahora < o.espera) {
                    o.perro.getNavigation().moveTo(p, 1.2);
                    continue;
                }
                p.spawnAtLocation(o.level, new ItemStack(Items.BONE));
                decir(p, "Tu perro te trajo un hueso... algo viene.");
                o.barra = new ServerBossEvent(UUID.randomUUID(), Component.literal("\uE700 Los esqueletos se acercan"),
                        BossEvent.BossBarColor.WHITE, BossEvent.BossBarOverlay.PROGRESS);
                o.barra.addPlayer(p);
                o.espera = ahora + 100;
                continue;
            }
            o.vivos.removeIf(m -> {
                if (m.isAlive() && m.distanceTo(p) > 48) m.discard();
                return !m.isAlive();
            });
            if (!o.vivos.isEmpty()) {
                o.barra.setProgress(Math.min(1f, o.vivos.size() / 8f));
                for (Mob m : o.vivos) if (m.getTarget() == null) m.setTarget(p);
            } else if (o.espera == 0) {
                o.espera = ahora + 100;   // descanso entre oleadas
            } else if (ahora >= o.espera) {
                if (o.numero == 3) {
                    decir(p, "¡Sobreviviste a las 3 oleadas!");
                    terminar(o);
                    it.remove();
                    continue;
                }
                o.numero++;
                o.espera = 0;
                o.barra.setName(Component.literal("\uE700 Oleada " + o.numero + " de 3"));
                o.barra.setProgress(1f);
                for (int i = 0; i < 8; i++) crearEsqueleto(o, p);
            }
        }
    }

    private void crearEsqueleto(Oleada o, ServerPlayer p) {
        ServerLevel level = o.level;
        Entity nuevo = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("skeleton"))
                .create(level, EntitySpawnReason.EVENT);
        if (!(nuevo instanceof Mob m)) return;
        double angulo = level.getRandom().nextDouble() * Math.PI * 2;
        double lejos = 10 + level.getRandom().nextInt(5);
        BlockPos suelo = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, BlockPos.containing(
                p.getX() + Math.cos(angulo) * lejos, p.getY(), p.getZ() + Math.sin(angulo) * lejos));
        m.setPos(suelo.getX() + 0.5, suelo.getY(), suelo.getZ() + 0.5);
        m.finalizeSpawn(level, level.getCurrentDifficultyAt(suelo), EntitySpawnReason.EVENT, null);
        // Casco para que no se quemen con el sol
        m.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        m.setPersistenceRequired();
        m.setTarget(p);
        level.addFreshEntity(m);
        level.sendParticles(ParticleTypes.SPLASH, m.getX(), m.getY(), m.getZ(), 10, 0.3, 0.1, 0.3, 0);
        o.vivos.add(m);
    }

    private void terminar(Oleada o) {
        for (Mob m : o.vivos) m.discard();
        if (o.barra != null) o.barra.removeAllPlayers();
    }

    private static boolean es(Entity e, String nombre) {
        return e.getType().getDescriptionId().equals("entity.minecraft." + nombre);
    }

    private void decir(ServerPlayer p, String texto) {
        p.sendSystemMessage(Component.literal(texto));
    }
}
