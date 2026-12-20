package uk.co.bithatch.opensim.spawner.state;

import java.nio.file.Path;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import uk.co.bithatch.opensim.spawner.config.SpawnerProperties;
import uk.co.bithatch.opensim.spawner.domain.RegionInstanceData;
import uk.co.bithatch.opensim.spawner.domain.SimulatorInstanceData;
import uk.co.bithatch.opensim.spawner.domain.SimulatorLevel;

@Component
public class SimulatorStateRepository extends AbstractStateRepository<SimulatorInstanceData> {


    @Autowired
    public SimulatorStateRepository(ObjectMapper objectMapper, SpawnerProperties properties) {
        super(objectMapper, properties.getDataDir().resolve("simulators"), SimulatorInstanceData.class);
    }

    SimulatorStateRepository(ObjectMapper objectMapper, Path dataDir) {
    	super(objectMapper, dataDir, SimulatorInstanceData.class);
    }
    
    public Optional<RegionInstanceData> findAnyRegion() {
    	for(var simulator : list()) {
			if (simulator.getRegions() != null) {
				for (var region : simulator.getRegions()) {
					return Optional.of(region);
				}
			}
    	}
		return Optional.empty();
    }
    
    public Optional<RegionInstanceData> findRegion(String regionName) {
    	for(var simulator : list()) {
			if (simulator.getRegions() != null) {
				for (var region : simulator.getRegions()) {
					if (region.getName().equalsIgnoreCase(regionName)) {
						return Optional.of(region);
					}
				}
			}
    	}
		return Optional.empty();
	}

	public SimulatorInstanceData controllingSimulator() {
		var first = list().stream().findFirst();
		if(first.isPresent()) {
			var firstSimulator = first.get();
			if(firstSimulator.getLevel() == SimulatorLevel.STANDALONE) {
				return firstSimulator;
			}
			else {
				return list().stream().filter(s -> s.getLevel() == SimulatorLevel.ROBUST).findFirst().orElseThrow(() -> new IllegalStateException("No robust simulator instance found."));
			}
		}
		else {
			throw new IllegalStateException("No simulator instance found.");
		}
	}

}
