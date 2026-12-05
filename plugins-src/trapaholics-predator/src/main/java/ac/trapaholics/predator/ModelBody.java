package ac.trapaholics.predator;

import java.util.Optional;
import java.util.UUID;
import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.bukkit.platform.BukkitAdapter;
import kr.toxicity.model.api.tracker.EntityTracker;
import kr.toxicity.model.api.tracker.TrackerModifier;
import org.bukkit.entity.Mob;

final class ModelBody implements PredatorBody {
    static final String MODEL = "predator";

    private final EntityTracker tracker;

    private ModelBody(EntityTracker tracker) {
        this.tracker = tracker;
    }

    static Optional<PredatorBody> attach(Mob anchor, UUID viewer) {
        return BetterModel.model(MODEL).map(renderer -> new ModelBody(renderer.create(
                BukkitAdapter.adapt(anchor),
                TrackerModifier.DEFAULT,
                tracker -> tracker.getPipeline().viewFilter(player -> player.uuid().equals(viewer))
        )));
    }

    @Override
    public void follow(Mob anchor) {
    }

    @Override
    public void animate(String animation) {
        tracker.animate(animation);
    }

    @Override
    public void close() {
        tracker.close();
    }
}
