package uk.co.bithatch.opensim.spawner.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Locale;

import com.sshtools.jini.Data;
import com.sshtools.jini.INI;
import com.sshtools.jini.INIParseException;
import com.sshtools.jini.INIReader;
import com.sshtools.jini.INIWriter;

import uk.co.bithatch.opensim.spawner.api.SimulatorConfiguration;
import uk.co.bithatch.opensim.spawner.domain.SimulatorInstanceData;

public class OpenSimSimulatorConfiguration implements SimulatorConfiguration {

    private static final String PUBLIC_ENDPOINT = "${Const|BaseURL}:${Const|PublicPort}";
    private static final String PRIVATE_ENDPOINT = "${Const|BaseURL}:${Const|PrivatePort}";

    private final SpawnerProperties properties;
    private final SimulatorInstanceData sim;
    private final INI ini;

    public OpenSimSimulatorConfiguration(SimulatorInstanceData sim, SpawnerProperties properties) {
        this.properties = properties;
        this.sim = sim;
        this.ini = loadIni(activeConfigurationPath());
    }

    private Path simConfigDir() {
        return properties.getConfigDir().resolve("sims").resolve(sim.getName());
    }

    private Path activeConfigurationPath() {
        if (sim.getLevel() == null) {
            throw new IllegalArgumentException("Simulator level is required for " + sim.getName() + ".");
        }
        return switch (sim.getLevel()) {
            case GRID, STANDALONE -> simConfigDir().resolve("OpenSim.ini");
            case ROBUST -> Files.exists(simConfigDir().resolve("Robust.ini"))
                    ? simConfigDir().resolve("Robust.ini")
                    : simConfigDir().resolve("Robust.HG.ini");
        };
    }

    static INI loadIni(Path iniPath) {
        try {
            return new INIReader.Builder().
                    withInterpolator((sec, str) -> {
                        var doc = sec.document();
                        var pathParts = str.split("\\|");
                        Data section = doc;
                        for (var i = 0; i < pathParts.length - 1; i++) {
                            section = section.section(pathParts[i]);
                        }
                        return section.get(pathParts[pathParts.length - 1]);
                    }).
                    build().
                    read(iniPath);
        } catch (INIParseException | IOException e) {
            throw new IllegalStateException("Failed to load OpenSim configuration from " + iniPath + ".", e);
        }
    }

    @Override
    public String getBaseHostName() {
        return ini.section("Const").get("BaseHostname");
    }

    @Override
    public URL getBaseURL() {
        try {
            return URI.create(ini.section("Const").get("BaseURL")).toURL();
        } catch (MalformedURLException e) {
            throw new IllegalStateException("Invalid BaseURL in " + activeConfigurationPath() + ": "
                    + ini.section("Const").get("BaseURL"), e);
        }
    }

    @Override
    public int getPublicPort() {
        return ini.section("Const").getInt("PublicPort", 9000);
    }

    @Override
    public boolean isHypergridEnabled() {
        return switch (sim.getLevel()) {
            case ROBUST -> Files.exists(simConfigDir().resolve("Robust.HG.ini"))
                    && !Files.exists(simConfigDir().resolve("Robust.ini"));
            case GRID -> hasArchitecture("config-include/GridHypergrid.ini");
            case STANDALONE -> hasArchitecture("config-include/StandaloneHypergrid.ini");
        };
    }

    @Override
    public void enableHypergrid() {
        if (isHypergridEnabled()) {
            validateHypergridConfiguration();
            return;
        }

        switch (sim.getLevel()) {
            case STANDALONE -> enableStandaloneHypergrid();
            case GRID -> enableGridHypergrid();
            case ROBUST -> enableRobustHypergrid();
        }
        validateHypergridConfiguration();
    }

    @Override
    public void validateHypergridConfiguration() {
        if (!isHypergridEnabled()) {
            throw new IllegalStateException("Hypergrid is not enabled for simulator " + sim.getName() + ".");
        }

        switch (sim.getLevel()) {
            case STANDALONE -> {
                validateValue(simConfigDir().resolve("OpenSim.ini"), "Architecture", "Include-Architecture",
                        "config-include/StandaloneHypergrid.ini");
                var common = simConfigDir().resolve("config-include/StandaloneCommon.ini");
                validateValue(common, "Hypergrid", "HomeURI", PUBLIC_ENDPOINT);
                validateValue(common, "Hypergrid", "GatekeeperURI", PUBLIC_ENDPOINT);
                validateValue(common, "LoginService", "SRV_HomeURI", "${Hypergrid|HomeURI}");
                validateLoginServiceEndpoints(common, false);
                validateRegionHostNames();
            }
            case GRID -> {
                validateValue(simConfigDir().resolve("OpenSim.ini"), "Architecture", "Include-Architecture",
                        "config-include/GridHypergrid.ini");
                var common = simConfigDir().resolve("config-include/GridCommon.ini");
                validateValue(common, "GridService", "Gatekeeper", PUBLIC_ENDPOINT);
                validateValue(common, "GridService", "GridServerURI", PRIVATE_ENDPOINT);
                validateValue(common, "Messaging", "Gatekeeper", PUBLIC_ENDPOINT);
                validateValue(common, "HGInventoryAccessModule", "HomeURI", PUBLIC_ENDPOINT);
                validateValue(common, "HGInventoryAccessModule", "Gatekeeper", PUBLIC_ENDPOINT);
                validateValue(common, "UserAgentService", "UserAgentServerURI", PUBLIC_ENDPOINT);
            }
            case ROBUST -> {
                var hg = simConfigDir().resolve("Robust.HG.ini");
                validateLoginServiceEndpoints(hg, true);
                validateValue(hg, "LoginService", "GatekeeperURI", PUBLIC_ENDPOINT);
                validateValue(hg, "GatekeeperService", "ExternalName", PUBLIC_ENDPOINT);
                validateValue(hg, "HGInventoryService", "HomeURI", PUBLIC_ENDPOINT);
                validateValue(hg, "HGAssetService", "HomeURI", PUBLIC_ENDPOINT);
            }
        }
    }

    private boolean hasArchitecture(String architecture) {
        return architecture.equals(loadIni(simConfigDir().resolve("OpenSim.ini"))
                .section("Architecture").get("Include-Architecture", ""));
    }

    private void enableStandaloneHypergrid() {
        ensureArchitectureFile("StandaloneHypergrid.ini");
        updateIni(simConfigDir().resolve("OpenSim.ini"), (document) ->
                document.obtainSection("Architecture").put("Include-Architecture", "config-include/StandaloneHypergrid.ini"));

        updateIni(simConfigDir().resolve("config-include/StandaloneCommon.ini"), (document) -> {
            document.obtainSection("Hypergrid").put("HomeURI", PUBLIC_ENDPOINT);
            document.obtainSection("Hypergrid").put("GatekeeperURI", PUBLIC_ENDPOINT);
            setLoginServiceEndpoints(document, false);
        });
        updateRegionHostNames();
    }

    private void enableGridHypergrid() {
        ensureArchitectureFile("GridHypergrid.ini");
        updateIni(simConfigDir().resolve("OpenSim.ini"), (document) ->
                document.obtainSection("Architecture").put("Include-Architecture", "config-include/GridHypergrid.ini"));

        updateIni(simConfigDir().resolve("config-include/GridCommon.ini"), (document) -> {
            document.obtainSection("GridService").put("Gatekeeper", PUBLIC_ENDPOINT);
            document.obtainSection("GridService").put("GridServerURI", PRIVATE_ENDPOINT);
            document.obtainSection("Messaging").put("Gatekeeper", PUBLIC_ENDPOINT);
            document.obtainSection("HGInventoryAccessModule").put("HomeURI", PUBLIC_ENDPOINT);
            document.obtainSection("HGInventoryAccessModule").put("Gatekeeper", PUBLIC_ENDPOINT);
            document.obtainSection("UserAgentService").put("UserAgentServerURI", PUBLIC_ENDPOINT);
        });
    }

    private void enableRobustHypergrid() {
        var active = simConfigDir().resolve("Robust.ini");
        var hypergrid = simConfigDir().resolve("Robust.HG.ini");
        if (!Files.isRegularFile(hypergrid)) {
            throw new IllegalStateException("Missing Hypergrid configuration " + hypergrid + ".");
        }
        if (!Files.isRegularFile(active)) {
            throw new IllegalStateException("Missing active Robust configuration " + active + ".");
        }

        updateIni(hypergrid, (document) -> {
            setLoginServiceEndpoints(document, true);
            document.obtainSection("LoginService").put("GatekeeperURI", PUBLIC_ENDPOINT);
            document.obtainSection("GatekeeperService").put("ExternalName", PUBLIC_ENDPOINT);
            document.obtainSection("HGInventoryService").put("HomeURI", PUBLIC_ENDPOINT);
            document.obtainSection("HGAssetService").put("HomeURI", PUBLIC_ENDPOINT);
        });

        try {
            Files.move(active, simConfigDir().resolve("Robust.ini.keep"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to activate Robust Hypergrid configuration for " + sim.getName() + ".", e);
        }
    }

    private void setLoginServiceEndpoints(INI document, boolean groups) {
        var loginService = document.obtainSection("LoginService");
        loginService.put("SRV_HomeURI", groups ? PUBLIC_ENDPOINT : "${Hypergrid|HomeURI}");
        loginService.put("SRV_InventoryServerURI", PUBLIC_ENDPOINT);
        loginService.put("SRV_AssetServerURI", PUBLIC_ENDPOINT);
        loginService.put("SRV_ProfileServerURI", PUBLIC_ENDPOINT);
        loginService.put("SRV_FriendsServerURI", PUBLIC_ENDPOINT);
        loginService.put("SRV_IMServerURI", PUBLIC_ENDPOINT);
        if (groups) {
            loginService.put("SRV_GroupsServerURI", PUBLIC_ENDPOINT);
        }
    }

    private void validateLoginServiceEndpoints(Path path, boolean groups) {
        validateValue(path, "LoginService", "SRV_HomeURI", groups ? PUBLIC_ENDPOINT : "${Hypergrid|HomeURI}");
        validateValue(path, "LoginService", "SRV_InventoryServerURI", PUBLIC_ENDPOINT);
        validateValue(path, "LoginService", "SRV_AssetServerURI", PUBLIC_ENDPOINT);
        validateValue(path, "LoginService", "SRV_ProfileServerURI", PUBLIC_ENDPOINT);
        validateValue(path, "LoginService", "SRV_FriendsServerURI", PUBLIC_ENDPOINT);
        validateValue(path, "LoginService", "SRV_IMServerURI", PUBLIC_ENDPOINT);
        if (groups) {
            validateValue(path, "LoginService", "SRV_GroupsServerURI", PUBLIC_ENDPOINT);
        }
    }

    private void updateRegionHostNames() {
        var regionsDir = simConfigDir().resolve("Regions");
        if (!Files.isDirectory(regionsDir)) {
            throw new IllegalStateException("Regions directory is missing for simulator " + sim.getName() + ".");
        }
        try (var paths = Files.list(regionsDir)) {
            paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ini"))
                    .sorted(Comparator.comparing(Path::toString))
                    .forEach(path -> updateIni(path, document -> document.sections().values().stream()
                            .flatMap(java.util.Arrays::stream)
                            .forEach(section -> section.put("ExternalHostName", getBaseHostName()))));
        } catch (IOException | UncheckedIOException e) {
            throw new IllegalStateException("Failed to update region host names for simulator " + sim.getName() + ".", e);
        }
    }

    private void validateRegionHostNames() {
        var regionsDir = simConfigDir().resolve("Regions");
        if (!Files.isDirectory(regionsDir)) {
            throw new IllegalStateException("Regions directory is missing for simulator " + sim.getName() + ".");
        }
        try (var paths = Files.list(regionsDir)) {
            paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ini"))
                    .sorted(Comparator.comparing(Path::toString))
                    .forEach(path -> {
                        var document = loadIni(path);
                        document.sections().values().stream().flatMap(java.util.Arrays::stream).forEach(section -> {
                            var actual = section.get("ExternalHostName", "");
                            if (!getBaseHostName().equals(actual)) {
                                throw new IllegalStateException("Region " + section.key() + " in " + path
                                        + " has ExternalHostName '" + actual + "', expected '" + getBaseHostName() + "'.");
                            }
                        });
                    });
        } catch (IOException e) {
            throw new IllegalStateException("Failed to validate region host names for simulator " + sim.getName() + ".", e);
        }
    }

    private void ensureArchitectureFile(String fileName) {
        var target = simConfigDir().resolve("config-include").resolve(fileName);
        if (Files.exists(target)) {
            return;
        }
        var resource = "/configuration/" + sim.getLevel().name().toLowerCase(Locale.ROOT)
                + "/config-include/" + fileName;
        try (var input = OpenSimSimulatorConfiguration.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("Missing Hypergrid architecture resource " + resource + ".");
            }
            Files.createDirectories(target.getParent());
            Files.copy(input, target);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to install Hypergrid architecture file " + target + ".", e);
        }
    }

    private static void validateValue(Path path, String section, String key, String expected) {
        var document = loadIni(path);
        var values = document.obtainSection(section).rawValues().get(key);
        var actual = values == null || values.length == 0 ? "" : values[0];
        if (!expected.equals(actual)) {
            throw new IllegalStateException("Invalid " + section + "." + key + " in " + path + ": expected '"
                    + expected + "' but found '" + actual + "'.");
        }
    }

    private static void updateIni(Path path, java.util.function.Consumer<INI> update) {
        var document = loadIni(path);
        update.accept(document);
        try {
            new INIWriter.Builder().build().write(document, path);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write OpenSim configuration " + path + ".", e);
        }
    }
}