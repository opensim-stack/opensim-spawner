package uk.co.bithatch.opensim.spawner.config;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;

import com.sshtools.jini.Data;
import com.sshtools.jini.INI;
import com.sshtools.jini.INIParseException;
import com.sshtools.jini.INIReader;

import uk.co.bithatch.opensim.spawner.api.SimulatorConfiguration;
import uk.co.bithatch.opensim.spawner.domain.SimulatorInstanceData;

public class OpenSimSimulatorConfiguration implements SimulatorConfiguration {
	
	private final INI ini;
	private final SpawnerProperties properties;
	private final SimulatorInstanceData sim;

    public OpenSimSimulatorConfiguration(SimulatorInstanceData sim, SpawnerProperties properties) {
    	this.properties = properties;
    	this.sim = sim;
    	switch(sim.getLevel()) {
    	case GRID:
    		ini = loadIni(simConfigDir().resolve("OpenSim.ini"));
			break;
		case STANDALONE:
			ini = loadIni(simConfigDir().resolve("OpenSim.ini"));
			break;
		case ROBUST:
			if(isHypergridEnabled()) {
				ini = loadIni(simConfigDir().resolve("Robust.HG.ini"));
			} else {
				ini = loadIni(simConfigDir().resolve("Robust.ini"));
			}
			break;
		default:
			throw new IllegalArgumentException("Unknown simulator level: " + sim.getLevel());
    	}
    }

	private Path simConfigDir() {
		return properties.getConfigDir().resolve("sims").resolve(sim.getName());
	}
    
    static INI loadIni(Path iniPath) {
		try {
			return new INIReader.Builder().
					withInterpolator((sec,str) -> {
						var doc = sec.document();
						var pathParts = str.split("\\|");
						Data section = doc;
						for(var i = 0 ; i < pathParts.length - 1 ; i++) {
							section = section.section(pathParts[i]);
						}
						return section.get(pathParts[pathParts.length - 1]);
					}).
					build().
					read(iniPath);
		} catch (INIParseException | IOException e) {
			throw new IllegalStateException("Failed to load OpenSim.ini from " + iniPath + ".", e);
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
			throw new IllegalStateException("Invalid BaseURL in OpenSim.ini: " + ini.section("Const").get("BaseURL"), e);
		}
	}

	@Override
	public int getPublicPort() {
		return ini.section("Const").getInt("PublicPort", 9000);
	}

	@Override
	public boolean isHypergridEnabled() {
		if(Files.exists(simConfigDir().resolve("Robust.HG.ini"))) {
			return true;
		}
		else {
			var iarch = ini.section("Architecture").get("Include-Architecture", "");
			return iarch.equals("config-include/GridHypergrid.ini") || iarch.equals("config-include/StandaloneHypergrid.ini");
		}
	}
    

}
