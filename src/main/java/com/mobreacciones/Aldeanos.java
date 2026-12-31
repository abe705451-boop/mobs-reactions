package com.mobreacciones;

import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.phys.Vec3;

public class Aldeanos implements ModInitializer {
    public static final Set<UUID> OCUPADOS = new HashSet<>();

    private static class Juego { Villager bebe; Mob golem; long fin; int paso; }
    private static class Robo { Villager ladron; Villager ayudante; ServerLevel level; long inicio; boolean atrapado; }
    private static class Objeto { Villager v; long fin; }
    private static class Disculpa { Villager v; Component antes; long fin; }
    private static class Pesca { Villager v; BlockPos agua; long inicio; }

    private final List<Juego> juegos = new ArrayList<>();
    private final Map<UUID, Robo> robos = new HashMap<>();
    private final Map<UUID, Objeto> enMano = new HashMap<>();
    private final List<Disculpa> disculpas = new ArrayList<>();
    private final Map<UUID, Pesca> pescas = new HashMap<>();
    private final Map<UUID, String> hazanas = new HashMap<>();
    private final Map<UUID, Long> escribio = new HashMap<>();
    private final Random azar = new Random();
    private int ticks;

    @Override
    public void onInitialize() {
        ServerLivingEntityEvents.AFTER_DEATH.register((victima, fuente) -> {
            if (fuente.getEntity() instanceof ServerPlayer p) {
                hazanas.put(p.getUUID(), "venció a un " + victima.getName().getString());
            }
        });

        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide() || hand != InteractionHand.MAIN_HAND
                    || !(player instanceof ServerPlayer p) || !(entity instanceof Villager v)) {
                return InteractionResult.PASS;
            }
            Robo r = robos.get(p.getUUID());
            if (r == null || r.atrapado) return InteractionResult.PASS;
            if (v == r.ladron) {
                devolver(p, r);
                return InteractionResult.SUCCESS;
            }
            if (!v.isBaby() && p.isShiftKeyDown()) {
                r.ayudante = v;
                OCUPADOS.add(v.getUUID());
                decir(p, "¡El aldeano sale a perseguirlo!");
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });

        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }

    private void tick(MinecraftServer server) {
        if (++ticks % 5 != 0) return;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.isSpectator() || !p.isAlive()) continue;
            ServerLevel level = p.level();
            if (p.isFallFlying()) hazanas.put(p.getUUID(), "surcó el cielo con sus alas");
            robo(p);
            if (ticks % 20 != 0) continue;
            List<Villager> aldeanos = level.getEntitiesOfClass(Villager.class, p.getBoundingBox().inflate(24));
            if (!aldeanos.isEmpty()) {
                jugarConGolem(level, aldeanos);
                flores(level, aldeanos);
                if (ticks % 40 == 0) incendios(level, p, aldeanos);
                if (ticks % 600 == 0) empezarRobo(p, aldeanos);
                if (ticks % 200 == 0) oficios(p, aldeanos);
            }
            if (ticks % 40 == 0) dianas(level, p);
        }
        moverJuegos();
        moverPescas();
        limpiar();
    }

    // ---------- Jugar con el gólem ----------
    private void jugarConGolem(ServerLevel level, List<Villager> aldeanos) {
        for (Villager v : aldeanos) {
            // Cada 30 segundos, 45% de que se ponga a jugar
            if (ticks % 600 != 0 || !v.isBaby() || OCUPADOS.contains(v.getUUID()) || azar.nextInt(100) >= 45) continue;
            List<Mob> golems = level.getEntitiesOfClass(Mob.class, v.getBoundingBox().inflate(12), m -> es(m, "iron_golem"));
            if (golems.isEmpty()) continue;
            Juego j = new Juego();
            j.bebe = v;
            j.golem = golems.get(0);
            j.fin = level.getGameTime() + 200;
            juegos.add(j);
            OCUPADOS.add(v.getUUID());
        }
    }

    private void moverJuegos() {
        juegos.removeIf(j -> {
            if (!j.bebe.isAlive() || !j.golem.isAlive() || j.bebe.level().getGameTime() > j.fin) {
                OCUPADOS.remove(j.bebe.getUUID());
                return true;
            }
            double ang = ++j.paso * 0.7;
            j.bebe.getNavigation().moveTo(j.golem.getX() + Math.cos(ang) * 2, j.golem.getY(),
                    j.golem.getZ() + Math.sin(ang) * 2, 0.8);
            if (j.paso % 3 == 0) j.bebe.getJumpControl().jump();
            return false;
        });
    }

    // ---------- La flor del gólem ----------
    private void flores(ServerLevel level, List<Villager> aldeanos) {
        for (Villager v : aldeanos) {
            if (!v.getMainHandItem().isEmpty() || azar.nextInt(60) != 0) continue;
            if (level.getEntitiesOfClass(Mob.class, v.getBoundingBox().inflate(2.5), m -> es(m, "iron_golem")).isEmpty()) continue;
            sostener(v, Items.POPPY, 1200);
            corazon(level, v);
        }
    }

    // ---------- Apagar incendios ----------
    private void incendios(ServerLevel level, ServerPlayer p, List<Villager> aldeanos) {
        List<BlockPos> fuegos = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(p.blockPosition().offset(-12, -4, -12), p.blockPosition().offset(12, 8, 12))) {
            if (level.getBlockState(pos).getBlock() instanceof BaseFireBlock) fuegos.add(pos.immutable());
        }
        if (fuegos.isEmpty()) return;
        for (Villager v : aldeanos) {
            if (v.isBaby() || fuegos.isEmpty()) continue;
            BlockPos fuego = fuegos.get(0);
            double d = v.position().distanceTo(Vec3.atCenterOf(fuego));
            if (d > 6) {
                v.getNavigation().moveTo(fuego.getX(), fuego.getY(), fuego.getZ(), 0.8);
                continue;
            }
            sostener(v, Items.POTION, 100);
            v.getLookControl().setLookAt(fuego.getX(), fuego.getY(), fuego.getZ());
            level.sendParticles(ParticleTypes.SPLASH, fuego.getX() + 0.5, fuego.getY() + 0.5, fuego.getZ() + 0.5,
                    40, 0.4, 0.4, 0.4, 0);
            level.removeBlock(fuego, false);
            fuegos.remove(0);
        }
    }

    // ---------- Robo de esmeraldas ----------
    private void empezarRobo(ServerPlayer p, List<Villager> aldeanos) {
        if (robos.containsKey(p.getUUID())) return;
        for (Villager v : aldeanos) {
            if (!v.isBaby() || OCUPADOS.contains(v.getUUID()) || v.distanceTo(p) > 5 || azar.nextInt(100) >= 25) continue;
            if (!sacarEsmeralda(p.getInventory()) && !sacarDeCofre(p.level(), v.blockPosition())) continue;
            Robo r = new Robo();
            r.ladron = v;
            r.level = p.level();
            r.inicio = r.level.getGameTime();
            robos.put(p.getUUID(), r);
            OCUPADOS.add(v.getUUID());
            sostener(v, Items.EMERALD, 1200);
            decir(p, "¡Un niño aldeano te robó una esmeralda! Atrápalo con clic derecho, o agáchate y haz clic en un adulto.");
            return;
        }
    }

    private boolean sacarEsmeralda(Container c) {
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack s = c.getItem(i);
            if (s.is(Items.EMERALD)) {
                s.shrink(1);
                c.setChanged();
                return true;
            }
        }
        return false;
    }

    private boolean sacarDeCofre(ServerLevel level, BlockPos centro) {
        for (BlockPos pos : BlockPos.betweenClosed(centro.offset(-4, -2, -4), centro.offset(4, 2, 4))) {
            if (level.getBlockEntity(pos) instanceof Container c && sacarEsmeralda(c)) return true;
        }
        return false;
    }

    private void robo(ServerPlayer p) {
        Robo r = robos.get(p.getUUID());
        if (r == null) return;
        long pasado = p.level().getGameTime() - r.inicio;
        // Si pasa demasiado tiempo o desaparece, la esmeralda vuelve sola
        if (!r.ladron.isAlive() || p.level() != r.level || pasado > 1200) {
            devolver(p, r);
            return;
        }
        if (r.ayudante != null && r.ayudante.isAlive()) {
            if (!r.atrapado) {
                r.ayudante.getNavigation().moveTo(r.ladron, 0.9);
                if (r.ayudante.distanceTo(r.ladron) < 1.8) r.atrapado = true;
            }
            if (r.atrapado) {
                r.ayudante.getNavigation().moveTo(p, 0.6);
                r.ladron.getNavigation().moveTo(p, 0.6);
                if (r.ladron.distanceTo(p) < 2.5) devolver(p, r);
                return;
            }
        }
        if (r.ladron.distanceTo(p) < 10) {
            Vec3 lejos = DefaultRandomPos.getPosAway(r.ladron, 10, 4, p.position());
            if (lejos != null && (r.ladron.getNavigation().isDone() || ticks % 20 == 0)) {
                r.ladron.getNavigation().moveTo(lejos.x, lejos.y, lejos.z, 0.65);
            }
        }
    }

    private void devolver(ServerPlayer p, Robo r) {
        robos.remove(p.getUUID());
        OCUPADOS.remove(r.ladron.getUUID());
        if (r.ayudante != null) OCUPADOS.remove(r.ayudante.getUUID());
        r.ladron.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        enMano.remove(r.ladron.getUUID());
        p.spawnAtLocation(p.level(), new ItemStack(Items.EMERALD, 1));
        if (!r.ladron.isAlive()) return;
        Disculpa d = new Disculpa();
        d.v = r.ladron;
        d.antes = r.ladron.getCustomName();
        d.fin = p.level().getGameTime() + 100;
        r.ladron.setCustomName(Component.literal("Lo siento"));
        r.ladron.setCustomNameVisible(true);
        disculpas.add(d);
    }

    // ---------- Libreros y pescadores ----------
    private void oficios(ServerPlayer p, List<Villager> aldeanos) {
        ServerLevel level = p.level();
        for (Villager v : aldeanos) {
            if (v.isBaby() || v.isSleeping() || OCUPADOS.contains(v.getUUID())) continue;
            if (v.getVillagerData().profession().is(VillagerProfession.LIBRARIAN)) {
                escribir(level, p, v);
            } else if (v.getVillagerData().profession().is(VillagerProfession.FISHERMAN) && !pescas.containsKey(v.getUUID())) {
                for (BlockPos pos : BlockPos.betweenClosed(v.blockPosition().offset(-6, -3, -6), v.blockPosition().offset(6, 0, 6))) {
                    // Agua de al menos dos bloques de profundidad y con aire encima
                    if (level.getBlockState(pos).is(Blocks.WATER) && level.getBlockState(pos.below()).is(Blocks.WATER)
                            && level.getBlockState(pos.above()).isAir()) {
                        Pesca f = new Pesca();
                        f.v = v;
                        f.agua = pos.immutable();
                        f.inicio = level.getGameTime();
                        pescas.put(v.getUUID(), f);
                        OCUPADOS.add(v.getUUID());
                        sostener(v, Items.FISHING_ROD, 400);
                        break;
                    }
                }
            }
        }
    }

    private void moverPescas() {
        pescas.values().removeIf(f -> {
            long pasado = f.v.level().getGameTime() - f.inicio;
            if (!f.v.isAlive() || pasado > 300) {
                OCUPADOS.remove(f.v.getUUID());
                if (f.v.isAlive()) sostener(f.v, Items.COD, 100);
                return true;
            }
            if (f.v.position().distanceTo(Vec3.atCenterOf(f.agua)) > 3) {
                f.v.getNavigation().moveTo(f.agua.getX(), f.agua.getY() + 1, f.agua.getZ(), 0.6);
            } else {
                f.v.getNavigation().stop();
                f.v.getLookControl().setLookAt(f.agua.getX() + 0.5, f.agua.getY() + 0.5, f.agua.getZ() + 0.5);
                ((ServerLevel) f.v.level()).sendParticles(ParticleTypes.SPLASH,
                        f.agua.getX() + 0.5, f.agua.getY() + 1, f.agua.getZ() + 0.5, 3, 0.1, 0, 0.1, 0);
            }
            return false;
        });
    }

    private void escribir(ServerLevel level, ServerPlayer p, Villager v) {
        String hazana = hazanas.get(p.getUUID());
        long ahora = level.getGameTime();
        if (hazana == null || ahora - escribio.getOrDefault(v.getUUID(), -24000L) < 24000 || azar.nextInt(100) >= 30) return;
        for (BlockPos pos : BlockPos.betweenClosed(v.blockPosition().offset(-4, -1, -4), v.blockPosition().offset(4, 2, 4))) {
            BlockState estado = level.getBlockState(pos);
            if (!estado.is(Blocks.LECTERN) || estado.getValue(LecternBlock.HAS_BOOK)) continue;
            String[] inicios = { "Hoy el pan salió quemado, pero pasó algo mejor.",
                    "Mientras ordenaba estantes, escuché un alboroto.",
                    "El gólem jura que no lo vio, pero yo sí." };
            String[] finales = { "Desde entonces las gallinas hablan de ello.",
                    "Cobraré una esmeralda a quien quiera oírlo otra vez.",
                    "Por las dudas, cerré bien la puerta." };
            String texto = inicios[azar.nextInt(inicios.length)] + "\n\n"
                    + p.getName().getString() + " " + hazana + ".\n\n" + finales[azar.nextInt(finales.length)];
            ItemStack libro = new ItemStack(Items.WRITTEN_BOOK);
            libro.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(
                    Filterable.passThrough("Crónica del pueblo"), "El librero", 0,
                    List.of(Filterable.passThrough((Component) Component.literal(texto))), true));
            if (LecternBlock.tryPlaceBook(v, level, pos.immutable(), estado, libro)) {
                escribio.put(v.getUUID(), ahora);
                corazon(level, v);
            }
            return;
        }
    }

    // ---------- Illagers y dianas ----------
    private void dianas(ServerLevel level, ServerPlayer p) {
        Structure puesto = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValue(BuiltinStructures.PILLAGER_OUTPOST);
        if (puesto == null) return;
        for (Mob m : level.getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(32),
                e -> es(e, "pillager") && e.getTarget() == null)) {
            if (level.structureManager().getStructureAt(m.blockPosition(), puesto).getPieces().isEmpty()) continue;
            for (BlockPos pos : BlockPos.betweenClosed(m.blockPosition().offset(-10, -3, -10), m.blockPosition().offset(10, 5, 10))) {
                if (!level.getBlockState(pos).is(Blocks.TARGET)) continue;
                Entity flecha = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("arrow"))
                        .create(level, EntitySpawnReason.EVENT);
                if (!(flecha instanceof Projectile tiro)) return;
                m.getNavigation().stop();
                m.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                tiro.setPos(m.getX(), m.getEyeY() - 0.1, m.getZ());
                double dx = pos.getX() + 0.5 - m.getX();
                double dz = pos.getZ() + 0.5 - m.getZ();
                double dy = pos.getY() + 0.5 - (m.getEyeY() - 0.1) + Math.sqrt(dx * dx + dz * dz) * 0.06;
                tiro.shoot(dx, dy, dz, 1.6f, 3f);
                level.addFreshEntity(tiro);
                break;
            }
        }
    }

    // ---------- Ayudas ----------
    private void sostener(Villager v, Item item, int duracion) {
        v.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(item));
        v.setDropChance(EquipmentSlot.MAINHAND, 0f);
        Objeto o = new Objeto();
        o.v = v;
        o.fin = v.level().getGameTime() + duracion;
        enMano.put(v.getUUID(), o);
    }

    private void limpiar() {
        enMano.values().removeIf(o -> {
            if (o.v.level().getGameTime() < o.fin) return false;
            o.v.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            return true;
        });
        disculpas.removeIf(d -> {
            if (d.v.level().getGameTime() < d.fin) return false;
            d.v.setCustomName(d.antes);
            d.v.setCustomNameVisible(false);
            return true;
        });
    }

    private void corazon(ServerLevel level, Villager v) {
        level.sendParticles(ParticleTypes.HEART, v.getX(), v.getY() + v.getBbHeight() + 0.3, v.getZ(), 3, 0.2, 0.1, 0.2, 0);
    }

    private static boolean es(Entity e, String nombre) {
        return e.getType().getDescriptionId().equals("entity.minecraft." + nombre);
    }

    private void decir(ServerPlayer p, String texto) {
        p.sendSystemMessage(Component.literal(texto));
    }
}
