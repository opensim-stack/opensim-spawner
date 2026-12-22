package uk.co.bithatch.opensim.spawner.service;

import static uk.co.bithatch.opensim.spawner.domain.SpawnerStrings.normalize;

import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import uk.co.bithatch.opensim.spawner.config.OpenSimSimulatorConfiguration;
import uk.co.bithatch.opensim.spawner.config.SpawnerProperties;
import uk.co.bithatch.opensim.spawner.domain.RegionInstanceData;
import uk.co.bithatch.opensim.spawner.domain.SimulatorInstanceData;
import uk.co.bithatch.opensim.spawner.domain.SimulatorLevel;
import uk.co.bithatch.opensim.spawner.domain.SimulatorsComponent;
import uk.co.bithatch.opensim.spawner.state.SimulatorStateRepository;
import uk.co.bithatch.opensim.spawner.state.StackStateRepository;

@Service
public class SimulatorProvisioningService extends AbstractContainerGroupProvisioningService<SimulatorsComponent, SimulatorLevel,SimulatorStateRepository, SimulatorInstanceData> {

    private static final int MAX_IMPORT_RETRIES = 100;
    private static final Duration IMPORT_RETRY_DELAY = Duration.ofSeconds(10);

	private static final Logger LOG = LoggerFactory.getLogger(SimulatorProvisioningService.class);
    
    private final OARs oars;
	private final RandomPasswordService passwordService;
	private final OpenSimService openSimService;
	private final SimulatorLevelProfileService profileService;
	private final PortService portService;
	private final ImportService importService;
    
	public SimulatorProvisioningService(
			StackStateRepository stackStateRepository,
			SimulatorStateRepository stateRepository,
			DockerService dockerService,
            OpenSimService openSimService,
            SimulatorLevelProfileService profileService,
            RandomPasswordService passwordService,
            TemplateResolver templateResolver,
			SpawnerProperties properties,
            OARs oars,
            PortService portService,
			RandomPasswordService randomPasswordService,
			ImportService importService
			) {
		super(stackStateRepository, stateRepository, dockerService, templateResolver, properties, randomPasswordService, "sins");
		this.portService = portService;
		this.oars = oars;
		this.openSimService = openSimService;
		this.passwordService = passwordService;
		this.profileService = profileService;
		this.importService = importService;
	}

  public boolean hasActiveGridLoginService() {
    var candidates = stateRepository.list().stream()
        .filter((sim) -> sim.getLevel() != null && sim.getLevel().providesGridService())
        .toList();
    if (candidates.isEmpty()) {
      return false;
    }

    for (var sim : candidates) {
      try {
        var statuses = dockerService.getContainerStatuses(sim.getContainerIds());
        if (statuses.stream().anyMatch(ContainerStatus::running)) {
          return true;
        }
      } catch (RuntimeException e) {
        LOG.warn("Could not resolve container state while checking grid login availability for simulator {}.",
            sim.getName(),
            e);
      }
    }

    return false;
  }

	@Override
public Map<String, Object> getContainerGroupStatus(String name) {
	var map = new LinkedHashMap<String, Object>(super.getContainerGroupStatus(name));
	var sim = get(name);
	var cfg = new OpenSimSimulatorConfiguration(sim, properties);
	var baseURL = cfg.getBaseURL();
	map.put("baseHostName", cfg.getBaseHostName());
	map.put("baseURL", baseURL.toString());
	map.put("publicPort", cfg.getPublicPort());
	map.put("publicURL", cfg.getPublicURL());
	return map;
}

	public void importOAR(String simulatorName, String region, InputStream archiveStream, String archiveFileName, boolean merge, boolean skipAssets) {

		var simulator = stateRepository.load(normalize(simulatorName))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Simulator " + simulatorName + " not found."));

		importService.importOAR(getWorkspaceDir(simulator), normalize(region), archiveStream, archiveFileName, merge, skipAssets);
	}

    public synchronized SimulatorInstanceData createSim(String name, String levelName, Map<String, String> requestFields) {
        if (stateRepository.exists(name)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Simulator already exists.");
        }
        
        if(stateRepository.list().size() >= properties.getOpensimMaxSimulators()) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Maximum number of simulators reached.");
		}

        var createRequestFields = requestFields == null ? Map.<String, String>of() : requestFields;
        var level = SimulatorLevel.fromNullable(levelName);
        validateRequestedLevel(level);

        var port = defaultValue(createRequestFields.get("port"), () -> String.valueOf(portService.nextPort(level)));

        var sim = new SimulatorInstanceData();
        sim.setName(name);
        sim.setPort(Integer.parseInt(port));
        sim.setLevel(level);
        
        String oarName = null;
        OARs.OAR oar = null;
        
        if(level.requiresRegion()) {

            var password = defaultValue(createRequestFields.get("ownerPassword"),  passwordService::nextPassword);
            var first = valueOrFail(createRequestFields.get("ownerFirst"));
            var last = valueOrFail(createRequestFields.get("ownerLast"));
            var email = defaultEmail(first, last, createRequestFields.get("ownerEmail"));
            var uuid = defaultValue(createRequestFields.get("ownerUuid"), () -> UUID.randomUUID().toString());
            oarName = resolveRequestedOAR(level, createRequestFields);
    		
            oar = oars.getOAR(oarName);
            
            LOG.info("Creating simulator {} (level={}, port={}, ownerEmail={}, ownerUuid={}, ownerFirst={}, ownerLast={}, oar={}).",
                    name,
                    level.name(),
                    port,
                    email,
                    uuid,
                    first,
                    last,
                    oarName);
            
            var region = new RegionInstanceData();
            region.setName(defaultValue(createRequestFields.get("regionName"), name));
            region.setUuid(defaultValue(createRequestFields.get("regionUuid"), () -> UUID.randomUUID().toString()));
            region.setX(Integer.parseInt(defaultValue(createRequestFields.get("regionX"), () -> "1000")));
            region.setY(Integer.parseInt(defaultValue(createRequestFields.get("regionY"), () -> "1000")));
            region.setPort(sim.getPort());
            if(oar != null) {
	            region.setWidth(oar.sx());
	            region.setHeight(oar.sy());
	            region.setOar(oarName);
			}
            
            sim.setOwnerFirst(first);
            sim.setOwnerLast(last);
            sim.setOwnerPassword(password);
            sim.setOwnerEmail(email);
            sim.setOwnerUuid(uuid);
			sim.setRegions(new RegionInstanceData[] { region });
		}

        var materializedFiles = new ArrayList<java.nio.file.Path>();
        var createdContainerIds = new ArrayList<String>();
        var inheritHypergrid = !stateRepository.list().isEmpty()
                && stateRepository.list().stream()
                        .allMatch(existing -> new OpenSimSimulatorConfiguration(existing, properties).isHypergridEnabled());
        var containerRequestFields = new LinkedHashMap<>(createRequestFields);
        containerRequestFields.remove("ownerFirst");
        containerRequestFields.remove("ownerLast");
        containerRequestFields.remove("ownerEmail");
        containerRequestFields.remove("ownerPassword");
        containerRequestFields.remove("port");
        containerRequestFields.remove("oar");
        containerRequestFields.remove("regionUuid");
        containerRequestFields.remove("regionX");
        containerRequestFields.remove("regionY");
        sim.setRequestFields(containerRequestFields);
        
        try {

            stateRepository.save(sim);
            
            var plan = profileService.resolvePlan(sim, resolveEnvironment(profileService.component().getConstants(), containerRequestFields));
            LOG.info("Resolved {} container spec(s) for sim {}.", plan.containers().size(), name);

            materializeFiles(plan, materializedFiles);

            if (inheritHypergrid) {
                new OpenSimSimulatorConfiguration(sim, properties).enableHypergrid();
            }

            createdContainerIds.addAll(dockerService.createContainers(plan.containers()));
            LOG.info("Created {} container(s) for sim {}.", createdContainerIds.size(), sim);
            sim.setContainerIds(createdContainerIds);
            stateRepository.save(sim);

            dockerService.startContainers(createdContainerIds);
            LOG.info("Started {} container(s) for sim {}.", createdContainerIds.size(), name);
            waitForStartupWindow(createdContainerIds, Duration.ofMinutes(1), Duration.ofSeconds(2));
            LOG.info("Sim {} provisioned successfully.", name);
            

        	if(oar != null) {
        		// TODO standalone sims .. we need to wait for the console to be ready before we can import the OAR, otherwise it will fail with "Region not found" errors
        		LOG.info("Sim {} requires a region, importing OAR {}.", name, oarName);
	            var workspaceArchivePath = copyArchiveToWorkspace(oar.archivePath(), sim, materializedFiles);
	            
	            for(int i = 0 ; i < MAX_IMPORT_RETRIES ; i++) {
	            	try {
	            		openSimService.loadRegionArchive(workspaceArchivePath.toString());
	            		break;
	            	} catch(Exception e) {
	            		LOG.warn("Failed to import OAR {} for sim {}. Attempt {}/{}. {}", oarName, name, i+1, MAX_IMPORT_RETRIES, e.getMessage() == null ? "No message." : e.getMessage());
	            		if(i == MAX_IMPORT_RETRIES - 1) {
	            			throw e;
	            		}
 	            		else {
 	            			try {
 	            				Thread.sleep(IMPORT_RETRY_DELAY); // wait a bit for the region to be fully loade
 	            			} catch (InterruptedException e2) {
 	       	            		throw new RuntimeException("Interrupted while waiting for region to load.", e2);
 	       					}
 	            		}
	            	} 
	            }
	            		
        	}
            return sim;
        } catch (RuntimeException e) {
            LOG.error("Provisioning failed for sim {}. Starting rollback.", name, e);
            rollbackFailedProvision(name, createdContainerIds, materializedFiles);
            throw e;
        }
    }

  public synchronized void reconfigureSimulator(String name, Map<String, String> requestFields) {
    var sim = stateRepository.load(name)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Simulator not found."));
    var hypergridWasEnabled = new OpenSimSimulatorConfiguration(sim, properties).isHypergridEnabled();
    sim.setRequestFields(requestFields == null ? Map.of() : new LinkedHashMap<>(requestFields));
    stateRepository.save(sim);

    var oldContainerIds = sim.getContainerIds() == null ? java.util.List.<String>of() : new ArrayList<>(sim.getContainerIds());
    if (!oldContainerIds.isEmpty()) {
      try {
        dockerService.stopContainers(oldContainerIds);
      } catch (RuntimeException e) {
        LOG.warn("Failed to stop simulator {} before reprovisioning.", name, e);
      }
      dockerService.removeContainers(oldContainerIds);
    }

    var plan = profileService.resolvePlan(sim,
        resolveEnvironment(profileService.component().getConstants(), sim.getRequestFields()));
    var materializedFiles = new ArrayList<java.nio.file.Path>();
    materializeFiles(plan, materializedFiles);

    if (hypergridWasEnabled) {
      new OpenSimSimulatorConfiguration(sim, properties).enableHypergrid();
    }

    var createdContainerIds = dockerService.createContainers(plan.containers());
    sim.setContainerIds(createdContainerIds);
    stateRepository.save(sim);
    dockerService.startContainers(createdContainerIds);
    waitForStartupWindow(createdContainerIds, Duration.ofMinutes(1), Duration.ofSeconds(2));
  }

	@Override
	public Map<String, Object> toResponse(SimulatorInstanceData sim) {
        var status = new LinkedHashMap<String, Object>();
        status.put("name", sim.getName());
        status.put("level", sim.getLevel() == null ? null : sim.getLevel().name());
        status.put("ownerUuid", sim.getOwnerUuid());
        status.put("ownerFirst", sim.getOwnerFirst());
        status.put("ownerEmail", sim.getOwnerEmail());
        status.put("ownerLast", sim.getOwnerLast());
        status.put("port", sim.getPort());
	    if (sim.getRegions() == null) {
	      return status;
	    }
	    for(RegionInstanceData region : sim.getRegions()) {
				var regionStatus = new LinkedHashMap<String, Object>();
				regionStatus.put("uuid", region.getUuid());
				regionStatus.put("x", region.getX());
				regionStatus.put("y", region.getY());
				regionStatus.put("name", region.getName());
				regionStatus.put("oar", region.getOar());
				status.put("region", regionStatus);
		}
        return status;
	}

    private void validateRequestedLevel(SimulatorLevel requestedLevel) {
        var existingSims = stateRepository.list();
        if (existingSims.isEmpty()) {
            if (requestedLevel == SimulatorLevel.ROBUST || requestedLevel == SimulatorLevel.STANDALONE) {
                return;
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "First simulator level must be ROBUST or STANDALONE.");
        }

        var hasStandalone = existingSims.stream().anyMatch(sim -> sim.getLevel() == SimulatorLevel.STANDALONE);
        if (hasStandalone) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "A STANDALONE simulator is already running. No additional simulators can be created.");
        }

        var hasRobust = existingSims.stream().anyMatch(sim -> sim.getLevel() == SimulatorLevel.ROBUST);
        if (hasRobust) {
            if (requestedLevel == SimulatorLevel.GRID) {
                return;
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "When ROBUST exists, only GRID simulators can be created.");
        }

        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Cannot create simulator for current topology. Create a ROBUST root simulator first.");
    }

    private String resolveRequestedOAR(SimulatorLevel level, Map<String, String> requestFields) {
        var value = requestFields.get("oar");
        if("".equals(value) || "none".equalsIgnoreCase(value)) {
			return null;
		}
		var requested = nonBlankOrNull(value);
        if (requested != null) {
            return requested;
        }

        var profileDefault = nonBlankOrNull(profileService.resolveLevelField(level, "oar"));
        if (profileDefault != null) {
            return profileDefault;
        }

        var configuredOARs = oars.listNames();
        if (configuredOARs.isEmpty()) {
            throw new IllegalStateException("No OARs are configured in oars.properties.");
        }
        return configuredOARs.get(ThreadLocalRandom.current().nextInt(configuredOARs.size()));
    }

}
