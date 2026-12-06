package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Cue;
import com.mojang.math.Transformation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.block.data.CraftBlockData;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.joml.Quaternionf;
import org.joml.Vector3f;

// Entities that exist only on the clients they are sent to: never added to the world, never
// ticked or saved. This is the only class that uses Minecraft internals.
final class ClientEntities {
    private static final byte FIREWORK_EXPLODE = 17;
    private static final float VIEW_RANGE = 5f;

    private ClientEntities() {
    }

    static void send(Player player, Packet<?> packet) {
        ((CraftPlayer) player).getHandle().connection.send(packet);
    }

    static void send(Player player, List<Packet<?>> packets) {
        packets.forEach(packet -> send(player, packet));
    }

    static final class LaserBeam {
        private final Display.BlockDisplay entity;

        LaserBeam(World world, double x, double y, double z) {
            ServerLevel level = ((CraftWorld) world).getHandle();
            entity = new Display.BlockDisplay(EntityTypes.BLOCK_DISPLAY, level);
            entity.setPos(x, y, z);
            entity.setBrightnessOverride(Brightness.FULL_BRIGHT);
            entity.setViewRange(VIEW_RANGE);
        }

        void style(String dye, double length, boolean glow, int glowRgb) {
            Material concrete = Material.valueOf(dye.toUpperCase(Locale.ROOT) + "_CONCRETE");
            entity.setBlockState(((CraftBlockData) concrete.createBlockData()).getState());
            entity.setGlowingTag(glow);
            entity.setGlowColorOverride(glow ? glowRgb : -1);
            entity.setWidth((float) length * 2);
            entity.setHeight((float) length * 2);
        }

        // yaw and pitch are Minecraft angles (yaw 0 = south, pitch -90 = straight up).
        void aim(double yaw, double pitch, double length, double width, int interpolationTicks) {
            Quaternionf rotation = new Quaternionf()
                    .rotateY((float) Math.toRadians(-yaw))
                    .rotateX((float) Math.toRadians(pitch));
            float half = (float) width / 2;
            Vector3f translation = rotation.transform(new Vector3f(-half, -half, 0));
            Vector3f scale = new Vector3f((float) width, (float) width, (float) length);
            entity.setTransformation(new Transformation(translation, rotation, scale, new Quaternionf()));
            entity.setTransformationInterpolationDuration(interpolationTicks);
            entity.setTransformationInterpolationDelay(0);
        }

        List<Packet<?>> spawn() {
            List<Packet<?>> packets = new ArrayList<>();
            packets.add(addPacket(entity, Vec3.ZERO));
            List<SynchedEntityData.DataValue<?>> values = entity.getEntityData().getNonDefaultValues();
            if (values != null) {
                packets.add(new ClientboundSetEntityDataPacket(entity.getId(), values));
            }
            entity.getEntityData().packDirty();
            return packets;
        }

        List<Packet<?>> changes() {
            List<SynchedEntityData.DataValue<?>> dirty = entity.getEntityData().packDirty();
            return dirty == null ? List.of() : List.of(new ClientboundSetEntityDataPacket(entity.getId(), dirty));
        }

        Packet<?> remove() {
            return new ClientboundRemoveEntitiesPacket(entity.getId());
        }
    }

    // Spawns a rocket at the burst point, explodes it at once, and removes it.
    static List<Packet<?>> fireworkBurst(World world, double x, double y, double z, Cue.Firework cue) {
        ItemStack item = new ItemStack(Material.FIREWORK_ROCKET);
        FireworkMeta meta = (FireworkMeta) item.getItemMeta();
        meta.addEffect(FireworkEffect.builder()
                .with(FireworkEffect.Type.valueOf(cue.shape().name()))
                .withColor(cue.colors().stream().map(Color::fromRGB).toList())
                .withFade(cue.fade().stream().map(Color::fromRGB).toList())
                .trail(cue.trail())
                .flicker(cue.flicker())
                .build());
        item.setItemMeta(meta);

        FireworkRocketEntity rocket = new FireworkRocketEntity(((CraftWorld) world).getHandle(), x, y, z,
                CraftItemStack.asNMSCopy(item));
        List<Packet<?>> packets = new ArrayList<>();
        packets.add(addPacket(rocket, Vec3.ZERO));
        List<SynchedEntityData.DataValue<?>> values = rocket.getEntityData().getNonDefaultValues();
        if (values != null) {
            packets.add(new ClientboundSetEntityDataPacket(rocket.getId(), values));
        }
        packets.add(new ClientboundEntityEventPacket(rocket, FIREWORK_EXPLODE));
        packets.add(new ClientboundRemoveEntitiesPacket(rocket.getId()));
        return packets;
    }

    private static ClientboundAddEntityPacket addPacket(Entity entity, Vec3 movement) {
        return new ClientboundAddEntityPacket(entity.getId(), entity.getUUID(), entity.getX(), entity.getY(),
                entity.getZ(), 0f, 0f, entity.getType(), 0, movement, 0);
    }
}
