package com.hawkslol.zpbw.visualpreview;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

final class VisualSettings {
    enum Tint {
        AQUA("Aqua", 0xFF47DFD0),
        AMBER("Amber", 0xFFFFB44D),
        VIOLET("Violet", 0xFFBD9AFF),
        WHITE("White", 0xFFF4F7FB);

        final String label;
        final int argb;

        Tint(String label, int argb) {
            this.label = label;
            this.argb = argb;
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger("ZPBW Visual Preview");
    private final Path path;
    private boolean enabled = true;
    private Tint tint = Tint.AQUA;

    private VisualSettings(Path path) {
        this.path = path;
    }

    static VisualSettings load(Path path) {
        VisualSettings result = new VisualSettings(path);
        try (var reader = Files.newBufferedReader(path)) {
            var document = JsonParser.parseReader(reader);
            if (!document.isJsonObject()) return result;
            var object = document.getAsJsonObject();
            var enabled = object.get("enabled");
            if (enabled != null && enabled.isJsonPrimitive() && enabled.getAsJsonPrimitive().isBoolean()) {
                result.enabled = enabled.getAsBoolean();
            }
            var color = object.get("color");
            if (color != null && color.isJsonPrimitive() && color.getAsJsonPrimitive().isString()) {
                for (Tint choice : Tint.values()) {
                    if (choice.name().equalsIgnoreCase(color.getAsString())) result.tint = choice;
                }
            }
        } catch (NoSuchFileException ignored) {
            // A new profile uses the defaults until the first preference change.
        } catch (IOException | JsonParseException failure) {
            LOG.warn("Could not read visual preview preferences", failure);
        }
        return result;
    }

    boolean enabled() { return enabled; }
    Tint tint() { return tint; }

    boolean toggle() {
        enabled = !enabled;
        return save();
    }

    boolean nextColor() {
        Tint[] choices = Tint.values();
        tint = choices[(tint.ordinal() + 1) % choices.length];
        return save();
    }

    private boolean save() {
        var object = new JsonObject();
        object.addProperty("enabled", enabled);
        object.addProperty("color", tint.name().toLowerCase(Locale.ROOT));
        try {
            Files.createDirectories(path.getParent());
            Path temp = Files.createTempFile(path.getParent(), "zpbw-visual-", ".tmp");
            try {
                Files.writeString(temp, object + "\n");
                try {
                    Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException unavailable) {
                    Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            return true;
        } catch (IOException failure) {
            LOG.warn("Could not save visual preview preferences", failure);
            return false;
        }
    }
}
