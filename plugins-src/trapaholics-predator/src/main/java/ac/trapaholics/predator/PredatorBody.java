package ac.trapaholics.predator;

import org.bukkit.entity.Mob;

interface PredatorBody {
    void follow(Mob anchor);

    void animate(String animation);

    void brightness(int block, int sky);

    void close();
}
