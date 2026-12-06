package ac.trapaholics.rave;

import java.io.File;
import java.util.List;
import java.util.Optional;
import org.bukkit.configuration.file.YamlConfiguration;

// Bass-band envelope for one track (rate Hz, values 0..1), sampled by ShowDirector for speaker bounce.
record BassCurve(int rate, float[] values) {
    static Optional<BassCurve> load(File file) {
        if (!file.isFile()) {
            return Optional.empty();
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        int rate = yaml.getInt("rate", 0);
        List<Double> raw = yaml.getDoubleList("values");
        if (rate <= 0 || raw.isEmpty()) {
            return Optional.empty();
        }
        float[] values = new float[raw.size()];
        for (int i = 0; i < raw.size(); i++) {
            values[i] = (float) Math.clamp(raw.get(i), 0.0, 1.0);
        }
        return Optional.of(new BassCurve(rate, values));
    }

    float at(long positionMs) {
        if (values.length == 0 || positionMs < 0) {
            return 0;
        }
        double index = positionMs / 1000.0 * rate;
        int i = (int) Math.floor(index);
        if (i >= values.length - 1) {
            return values[values.length - 1];
        }
        if (i < 0) {
            return values[0];
        }
        float frac = (float) (index - i);
        return values[i] * (1 - frac) + values[i + 1] * frac;
    }
}
