package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Cue;
import com.mojang.math.Transformation;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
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
    static final float BEAM_VIEW_RANGE = 5.0f;
    static final float STRUCTURE_VIEW_RANGE = 2.5f;
    static final float DETAIL_VIEW_RANGE = 1.5f;

    private ClientEntities() {
    }

    static float viewRange(String model) {
        return switch (model) {
            case "laser_beam", "spot_beam" -> BEAM_VIEW_RANGE;
            case "truss", "speaker" -> STRUCTURE_VIEW_RANGE;
            default -> DETAIL_VIEW_RANGE;
        };
    }

    static void send(Player player, Packet<?> packet) {
        ((CraftPlayer) player).getHandle().connection.send(packet);
    }

    static void send(Player player, List<Packet<?>> packets) {
        packets.forEach(packet -> send(player, packet));
    }

    // An item display showing one of the resource pack's rave models. Models are built around
    // the entity origin and face +z; tinted models take their color from custom_model_data.
    static final class Part {
        // The item display renderer turns models half a turn around y; this undoes it.
        private static final Quaternionf UNFLIP = new Quaternionf().rotateY((float) Math.PI);

        private final Display.ItemDisplay entity;
        private final String model;

        Part(World world, double x, double y, double z, String model, boolean fullBright) {
            this.model = model;
            entity = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, ((CraftWorld) world).getHandle());
            entity.setPos(x, y, z);
            entity.setItemTransform(ItemDisplayContext.NONE);
            entity.setViewRange(viewRange(model));
            if (fullBright) {
                entity.setBrightnessOverride(Brightness.FULL_BRIGHT);
            }
            entity.setItemStack(item(null));
        }

        void color(int rgb) {
            entity.setItemStack(item(rgb));
        }

        void pose(Quaternionf rotation, Vector3f scale, int interpolationTicks) {
            pose(new Vector3f(), rotation, scale, interpolationTicks);
        }

        void pose(Vector3f translation, Quaternionf rotation, Vector3f scale, int interpolationTicks) {
            entity.setTransformation(new Transformation(translation, rotation, scale, UNFLIP));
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

        private net.minecraft.world.item.ItemStack item(Integer rgb) {
            ItemStack item = ItemStack.of(Material.PAPER);
            item.setData(DataComponentTypes.ITEM_MODEL, Key.key("rave", model));
            if (rgb != null) {
                item.setData(DataComponentTypes.CUSTOM_MODEL_DATA,
                        CustomModelData.customModelData().addColor(Color.fromRGB(rgb)).build());
            }
            return CraftItemStack.asNMSCopy(item);
        }
    }

    // yaw and pitch are Minecraft angles (yaw 0 = south, pitch -90 = straight up).
    static Quaternionf aim(double yaw, double pitch) {
        return new Quaternionf().rotateY((float) Math.toRadians(-yaw)).rotateX((float) Math.toRadians(pitch));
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
