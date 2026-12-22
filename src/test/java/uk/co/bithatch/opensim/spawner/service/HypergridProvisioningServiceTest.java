package uk.co.bithatch.opensim.spawner.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import uk.co.bithatch.opensim.spawner.config.SpawnerProperties;
import uk.co.bithatch.opensim.spawner.domain.SimulatorInstanceData;
import uk.co.bithatch.opensim.spawner.domain.SimulatorLevel;
import uk.co.bithatch.opensim.spawner.state.SimulatorStateRepository;

class HypergridProvisioningServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void requiresAtLeastOneConfiguredSimulator() {
        var repository = mock(SimulatorStateRepository.class);
        when(repository.list()).thenReturn(List.of());
        var service = new HypergridProvisioningService(repository, properties(), mock(DockerService.class));

        assertThrows(ResponseStatusException.class, service::enable);
    }

    @Test
    void enablesAllSimulatorsAndRestartsEveryContainer() throws Exception {
        var robust = simulator("services", SimulatorLevel.ROBUST, "robust-container");
        var grid = simulator("region", SimulatorLevel.GRID, "grid-container");
        copyResource("configuration/robust/Robust.ini", configDir(robust).resolve("Robust.ini"));
        copyResource("configuration/robust/Robust.HG.ini", configDir(robust).resolve("Robust.HG.ini"));
        copyResource("configuration/grid/OpenSim.ini", configDir(grid).resolve("OpenSim.ini"));
        copyResource("configuration/grid/config-include/GridCommon.ini",
                configDir(grid).resolve("config-include/GridCommon.ini"));

        var repository = mock(SimulatorStateRepository.class);
        var docker = mock(DockerService.class);
        when(repository.list()).thenReturn(List.of(robust, grid));
        var service = new HypergridProvisioningService(repository, properties(), docker);

        var status = service.enable();

        assertEquals(true, status.get("enabled"));
        assertTrue(Files.exists(configDir(robust).resolve("Robust.ini.keep")));
        verify(docker).restartContainers(List.of("robust-container", "grid-container"));
    }

    private SpawnerProperties properties() {
        var properties = new SpawnerProperties();
        properties.setConfigDir(tempDir.resolve("config"));
        return properties;
    }

    private Path configDir(SimulatorInstanceData simulator) {
        return tempDir.resolve("config").resolve("sims").resolve(simulator.getName());
    }

    private static SimulatorInstanceData simulator(String name, SimulatorLevel level, String containerId) {
        var simulator = new SimulatorInstanceData();
        simulator.setName(name);
        simulator.setLevel(level);
        simulator.setContainerIds(List.of(containerId));
        return simulator;
    }

    private static void copyResource(String resourceName, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try (var input = HypergridProvisioningServiceTest.class.getClassLoader().getResourceAsStream(resourceName)) {
            if (input == null) {
                throw new IllegalStateException("Missing test resource " + resourceName);
            }
            Files.copy(input, target);
        }
    }
}
