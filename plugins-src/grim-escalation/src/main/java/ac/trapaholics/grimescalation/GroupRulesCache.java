package ac.trapaholics.grimescalation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;

final class GroupRulesCache {

    private final Path punishmentsFile;
    private final Logger logger;
    private volatile GroupRules current = GroupRules.EMPTY;

    GroupRulesCache(Path punishmentsFile, Logger logger) {
        this.punishmentsFile = punishmentsFile;
        this.logger = logger;
    }

    GroupRules get() {
        return current;
    }

    boolean refresh() {
        try {
            current = GroupRules.parse(Files.readString(punishmentsFile, StandardCharsets.UTF_8));
            return true;
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            logger.warning("Could not read " + punishmentsFile + " for group context: " + e.getMessage());
            return false;
        }
    }
}
