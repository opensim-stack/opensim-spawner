package uk.co.bithatch.opensim.spawner.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import uk.co.bithatch.opensim.spawner.config.OpenSimSimulatorConfiguration;
import uk.co.bithatch.opensim.spawner.config.SpawnerProperties;
import uk.co.bithatch.opensim.spawner.domain.SimulatorInstanceData;
import uk.co.bithatch.opensim.spawner.domain.SimulatorLevel;
import uk.co.bithatch.opensim.spawner.state.SimulatorStateRepository;

@Service
public class HypergridProvisioningService {

    private static final Logger LOG = LoggerFactory.getLogger(HypergridProvisioningService.class);

    private final SimulatorStateRepository stateRepository;
    private final SpawnerProperties properties;
    private final DockerService dockerService;

    public HypergridProvisioningService(SimulatorStateRepository stateRepository,
            SpawnerProperties properties,
            DockerService dockerService) {
        this.stateRepository = stateRepository;
        this.properties = properties;
        this.dockerService = dockerService;
    }

    public Map<String, Object> status() {
        var simulators = stateRepository.list();
        var response = new LinkedHashMap<String, Object>();
        response.put("available", !simulators.isEmpty());
        if (simulators.isEmpty()) {
            response.put("enabled", false);
            response.put("partiallyEnabled", false);
            return response;
        }

        var configurations = simulators.stream()
                .map(sim -> Map.entry(sim, new OpenSimSimulatorConfiguration(sim, properties)))
                .toList();
        var enabledCount = configurations.stream().filter(entry -> entry.getValue().isHypergridEnabled()).count();
        var enabled = enabledCount == configurations.size();
        var publicService = configurations.stream()
                .filter(entry -> entry.getKey().getLevel() == SimulatorLevel.ROBUST
                        || entry.getKey().getLevel() == SimulatorLevel.STANDALONE)
                .findFirst()
                .orElse(configurations.getFirst());

        response.put("enabled", enabled);
        response.put("partiallyEnabled", enabledCount > 0 && !enabled);
        response.put("simulator", publicService.getKey().getName());
        response.put("level", publicService.getKey().getLevel().name());
        response.put("baseHostName", publicService.getValue().getBaseHostName());
        response.put("baseURL", publicService.getValue().getBaseURL().toString());
        response.put("publicPort", publicService.getValue().getPublicPort());
        response.put("publicURL", publicService.getValue().getPublicURL().toString());
        response.put("simulatorCount", simulators.size());
        return response;
    }

    public synchronized Map<String, Object> enable() {
        var simulators = stateRepository.list();
        if (simulators.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Hypergrid provisioning requires at least one configured simulator.");
        }

        var configurations = simulators.stream()
                .map(sim -> Map.entry(sim, new OpenSimSimulatorConfiguration(sim, properties)))
                .toList();
        if (configurations.stream().allMatch(entry -> entry.getValue().isHypergridEnabled())) {
            configurations.forEach(entry -> entry.getValue().validateHypergridConfiguration());
            return status();
        }

        var snapshots = new LinkedHashMap<SimulatorInstanceData, ConfigurationSnapshot>();
        for (var simulator : simulators) {
            snapshots.put(simulator, ConfigurationSnapshot.capture(simulatorDirectory(simulator)));
        }

        try {
            for (var entry : configurations) {
                LOG.info("Enabling Hypergrid configuration for simulator {} ({}).",
                        entry.getKey().getName(), entry.getKey().getLevel());
                entry.getValue().enableHypergrid();
            }

            var containerIds = simulators.stream()
                    .flatMap(sim -> safeContainerIds(sim).stream())
                    .distinct()
                    .toList();
            if (!containerIds.isEmpty()) {
                dockerService.restartContainers(containerIds);
            }
            return status();
        } catch (RuntimeException e) {
            rollback(snapshots);
            restartAfterRollback(simulators);
            LOG.error("Failed to enable Hypergrid; simulator configuration was rolled back.", e);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Failed to enable Hypergrid: " + e.getMessage(), e);
        }
    }

    private Path simulatorDirectory(SimulatorInstanceData simulator) {
        return properties.getConfigDir().resolve("sims").resolve(simulator.getName());
    }

    private static List<String> safeContainerIds(SimulatorInstanceData simulator) {
        var ids = simulator.getContainerIds();
        return ids == null ? List.of() : new ArrayList<>(ids);
    }

    private static void rollback(Map<SimulatorInstanceData, ConfigurationSnapshot> snapshots) {
        for (var snapshot : snapshots.values()) {
            try {
                snapshot.restore();
            } catch (IOException restoreFailure) {
                LOG.error("Failed to restore simulator configuration at {} after Hypergrid failure.",
                        snapshot.directory, restoreFailure);
            }
        }
    }

    private void restartAfterRollback(List<SimulatorInstanceData> simulators) {
        var ids = simulators.stream().flatMap(sim -> safeContainerIds(sim).stream()).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        try {
            dockerService.restartContainers(ids);
        } catch (RuntimeException restartFailure) {
            LOG.error("Failed to restart simulator containers after rolling back Hypergrid configuration.",
                    restartFailure);
        }
    }

    private static final class ConfigurationSnapshot {
        private final Path directory;
        private final Map<Path, byte[]> files;
        private final List<Path> directories;

        private ConfigurationSnapshot(Path directory, Map<Path, byte[]> files, List<Path> directories) {
            this.directory = directory;
            this.files = files;
            this.directories = directories;
        }

        private static ConfigurationSnapshot capture(Path directory) {
            if (!Files.isDirectory(directory)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Simulator configuration directory is missing: " + directory + ".");
            }
            var fileSnapshot = new LinkedHashMap<Path, byte[]>();
            var directorySnapshot = new ArrayList<Path>();
            try (var paths = Files.walk(directory)) {
                paths.sorted(Comparator.comparing(Path::toString)).forEach(path -> {
                    var relative = directory.relativize(path);
                    try {
                        if (Files.isDirectory(path)) {
                            directorySnapshot.add(relative);
                        } else if (Files.isRegularFile(path)) {
                            fileSnapshot.put(relative, Files.readAllBytes(path));
                        }
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                });
            } catch (IOException | java.io.UncheckedIOException e) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Failed to snapshot simulator configuration " + directory + ".", e);
            }
            return new ConfigurationSnapshot(directory, fileSnapshot, directorySnapshot);
        }

        private void restore() throws IOException {
            if (Files.exists(directory)) {
                try (var paths = Files.walk(directory)) {
                    for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(path);
                    }
                }
            }
            Files.createDirectories(directory);
            for (var relative : directories) {
                Files.createDirectories(directory.resolve(relative));
            }
            for (var entry : files.entrySet()) {
                var target = directory.resolve(entry.getKey());
                Files.createDirectories(target.getParent());
                Files.write(target, entry.getValue());
            }
        }
    }
}
