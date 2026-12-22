package uk.co.bithatch.opensim.spawner.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import uk.co.bithatch.opensim.spawner.domain.SimulatorInstanceData;
import uk.co.bithatch.opensim.spawner.domain.SimulatorLevel;

class OpenSimSimulatorConfigurationTest {

    @TempDir
    Path tempDir;

    @Test
    void enablesStandaloneHypergridAndUpdatesEveryRegion() throws Exception {
        var fixture = fixture("standalone", SimulatorLevel.STANDALONE);
        copyResource("configuration/standalone/OpenSim.ini", fixture.resolve("OpenSim.ini"));
        copyResource("configuration/standalone/config-include/StandaloneCommon.ini",
                fixture.resolve("config-include/StandaloneCommon.ini"));
        copyResource("configuration/standalone/Regions/Region.ini", fixture.resolve("Regions/Region.ini"));
        Files.writeString(fixture.resolve("Regions/Second.ini"), """
                [Second Region]
                RegionUUID = 00000000-0000-0000-0000-000000000002
                ExternalHostName = wrong.example
                """);
        var simulator = simulator("standalone", SimulatorLevel.STANDALONE);

        var configuration = new OpenSimSimulatorConfiguration(simulator, properties());
        assertFalse(configuration.isHypergridEnabled());
        configuration.enableHypergrid();

        assertTrue(configuration.isHypergridEnabled());
        assertEquals("%cfg.hostname%", INIValue.first(fixture.resolve("Regions/Region.ini"),
                "ExternalHostName"));
        assertEquals("%cfg.hostname%", INIValue.get(fixture.resolve("Regions/Second.ini"), "Second Region",
                "ExternalHostName"));
        assertTrue(Files.exists(fixture.resolve("config-include/StandaloneHypergrid.ini")));
        configuration.validateHypergridConfiguration();
    }

    @Test
    void enablesGridHypergridAndInstallsArchitecture() throws Exception {
        var fixture = fixture("grid", SimulatorLevel.GRID);
        copyResource("configuration/grid/OpenSim.ini", fixture.resolve("OpenSim.ini"));
        copyResource("configuration/grid/config-include/GridCommon.ini",
                fixture.resolve("config-include/GridCommon.ini"));
        var configuration = new OpenSimSimulatorConfiguration(simulator("grid", SimulatorLevel.GRID), properties());

        configuration.enableHypergrid();

        assertTrue(configuration.isHypergridEnabled());
        assertTrue(Files.exists(fixture.resolve("config-include/GridHypergrid.ini")));
        assertEquals("${Const|BaseURL}:${Const|PublicPort}",
                INIValue.get(fixture.resolve("config-include/GridCommon.ini"), "GridService", "Gatekeeper"));
        assertEquals("${Const|BaseURL}:${Const|PrivatePort}",
                INIValue.get(fixture.resolve("config-include/GridCommon.ini"), "GridService", "GridServerURI"));
        configuration.validateHypergridConfiguration();
    }

    @Test
    void activatesRobustHypergridByKeepingTheLegacyIni() throws Exception {
        var fixture = fixture("robust", SimulatorLevel.ROBUST);
        copyResource("configuration/robust/Robust.ini", fixture.resolve("Robust.ini"));
        copyResource("configuration/robust/Robust.HG.ini", fixture.resolve("Robust.HG.ini"));
        var configuration = new OpenSimSimulatorConfiguration(simulator("robust", SimulatorLevel.ROBUST), properties());

        assertFalse(configuration.isHypergridEnabled());
        configuration.enableHypergrid();

        assertTrue(configuration.isHypergridEnabled());
        assertFalse(Files.exists(fixture.resolve("Robust.ini")));
        assertTrue(Files.exists(fixture.resolve("Robust.ini.keep")));
        assertEquals("${Const|BaseURL}:${Const|PublicPort}",
                INIValue.get(fixture.resolve("Robust.HG.ini"), "GatekeeperService", "ExternalName"));
        configuration.validateHypergridConfiguration();
    }

    private SpawnerProperties properties() {
        var properties = new SpawnerProperties();
        properties.setConfigDir(tempDir.resolve("config"));
        return properties;
    }

    private Path fixture(String name, SimulatorLevel ignored) throws IOException {
        var path = tempDir.resolve("config").resolve("sims").resolve(name);
        Files.createDirectories(path);
        return path;
    }

    private static SimulatorInstanceData simulator(String name, SimulatorLevel level) {
        var simulator = new SimulatorInstanceData();
        simulator.setName(name);
        simulator.setLevel(level);
        return simulator;
    }

    private static void copyResource(String resourceName, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try (var input = OpenSimSimulatorConfigurationTest.class.getClassLoader().getResourceAsStream(resourceName)) {
            if (input == null) {
                throw new IllegalStateException("Missing test resource " + resourceName);
            }
            Files.copy(input, target);
        }
    }

    private static final class INIValue {
        private static String first(Path path, String key) {
            var section = OpenSimSimulatorConfiguration.loadIni(path).sections().values().stream()
                    .flatMap(java.util.Arrays::stream)
                    .findFirst().orElseThrow();
            var values = section.rawValues().get(key);
            return values == null || values.length == 0 ? "" : values[0];
        }

        private static String get(Path path, String sectionName, String key) {
            var values = OpenSimSimulatorConfiguration.loadIni(path).section(sectionName).rawValues().get(key);
            return values == null || values.length == 0 ? "" : values[0];
        }
    }
}