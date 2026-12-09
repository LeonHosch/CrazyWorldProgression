package ekuzo.crazyworldprogression.mobforge.script;

import ekuzo.crazyworldprogression.mobforge.MobForge;
import ekuzo.crazyworldprogression.mobforge.template.MobTemplateValidator;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class MobScriptRegistry {
	private final Path directory = FabricLoader.getInstance().getConfigDir().resolve("mobforge/scripts");
	private final MobScriptCode code = new MobScriptCode();
	private volatile Map<String, MobScript> scripts = Map.of();


	public synchronized ReloadResult reload() {
		Map<String, MobScript> loaded = new LinkedHashMap<>(); int failures = 0;
		try {
			Files.createDirectories(directory);
			try (var files = Files.list(directory)) {
				for (Path file : files.filter(Files::isRegularFile).filter(MobScriptRegistry::isScript)
						.sorted(Comparator.comparing(path -> path.getFileName().toString())).toList()) {
					try {
						String source = Files.readString(file, StandardCharsets.UTF_8);
						MobScript script = code.decode(source);
						if (!file.getFileName().toString().equals(script.id() + ".mfs"))
							throw new IllegalArgumentException("script ID must match its .mfs filename");
						validate(script);
						if (loaded.putIfAbsent(script.id(), script) != null)
							throw new IllegalArgumentException("duplicate script ID: " + script.id());
					} catch (Exception exception) {
						failures++; MobForge.LOGGER.warn("Failed to load script {}: {}", file.getFileName(), cleanMessage(exception));
					}
				}
			}
		} catch (IOException exception) { failures++; MobForge.LOGGER.error("Could not read script directory: {}", exception.getMessage()); }
		scripts = Map.copyOf(loaded);
		MobForge.LOGGER.info("Loaded {} MobForge scripts ({} failed).", loaded.size(), failures);
		return new ReloadResult(loaded.size(), failures);
	}

	private static void validate(MobScript script) {
		if (script.id() == null || !MobTemplateValidator.SAFE_ID.matcher(script.id()).matches()) throw new IllegalArgumentException("id must match [a-z0-9_-]+");
		// Commands and their inputs were checked when the script was read.
	}

	public Optional<MobScript> get(String id) { return Optional.ofNullable(scripts.get(id)); }
	public Collection<MobScript> all() { return scripts.values().stream().sorted(Comparator.comparing(MobScript::id)).toList(); }
	public synchronized String source(String id) throws IOException {
		MobScript script = get(id).orElseThrow(() -> new IllegalArgumentException("Unknown MobForge script: " + id));
		Path file = directory.resolve(script.id() + ".mfs").normalize();
		if (!file.getParent().equals(directory.normalize())) throw new IOException("unsafe script path");
		if (Files.isSymbolicLink(file)) throw new IOException("script source cannot be a symbolic link");
		return Files.readString(file, StandardCharsets.UTF_8);
	}
		public synchronized void saveSource(String source) throws IOException {
		writeSource(directory, source);
		reload();
	}
	static void writeSource(Path directory, String source) throws IOException {
		MobScriptCode code = new MobScriptCode();
		MobScript script = code.decode(source);
		validate(script); Files.createDirectories(directory);
		Path destination = directory.resolve(script.id() + ".mfs").normalize();
		if (!destination.getParent().equals(directory.normalize())) throw new IOException("unsafe script path");
		Path temporary = Files.createTempFile(directory, script.id() + "-", ".tmp");
		try {
			Files.writeString(temporary, source, StandardCharsets.UTF_8);
			MobScript roundTrip = code.decode(Files.readString(temporary, StandardCharsets.UTF_8)); validate(roundTrip);
			try { Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
			catch (AtomicMoveNotSupportedException ignored) { Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING); }
		} finally { Files.deleteIfExists(temporary); }
	}
	public synchronized boolean delete(String id) throws IOException {
		if (!MobTemplateValidator.SAFE_ID.matcher(id).matches()) return false;
		boolean deleted = Files.deleteIfExists(directory.resolve(id + ".mfs")); reload(); return deleted;
	}
	private static boolean isScript(Path path) { return path.getFileName().toString().toLowerCase().endsWith(".mfs"); }
	private static String cleanMessage(Exception exception) { Throwable cause = exception; while (cause.getCause() != null) cause = cause.getCause(); return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage(); }
	public record ReloadResult(int loaded, int failed) { }
}
