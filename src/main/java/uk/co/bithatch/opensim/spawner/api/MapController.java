package uk.co.bithatch.opensim.spawner.api;

import java.net.HttpURLConnection;
import java.net.URI;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import uk.co.bithatch.opensim.spawner.config.OpenSimSimulatorConfiguration;
import uk.co.bithatch.opensim.spawner.config.SpawnerProperties;
import uk.co.bithatch.opensim.spawner.state.SimulatorStateRepository;

@RestController
@RequestMapping("/maps")
public class MapController {

    private final SimulatorStateRepository simulatorStateRepository;
    private final SpawnerProperties properties;
    
    public MapController(
    		SimulatorStateRepository simulatorStateRepository,
	    		SpawnerProperties properties) {
    	this.simulatorStateRepository = simulatorStateRepository;
    	this.properties = properties;
    }

    @GetMapping(path = "/map-{map}-{regionX}-{regionY}-objects.jpg", produces = MediaType.IMAGE_JPEG_VALUE)
    public void map(HttpServletResponse response, @PathVariable String map, @PathVariable int regionX, @PathVariable int regionY) throws Exception {
    	try {
	    	var sim = simulatorStateRepository.controllingSimulator();
	    	var cfg = new OpenSimSimulatorConfiguration(sim, properties);
	    	var url = URI.create(cfg.getPublicURL().toString() + "/map-" + map + "-" + regionX + "-" + regionY + "-objects.jpg").toURL();
	    	HttpURLConnection conx = (HttpURLConnection)url.openConnection();
	    	if(conx.getResponseCode() != 200) {
	    		response.setStatus(conx.getResponseCode());
			}
	    	else {
		    	response.setContentType(conx.getContentType());
		    	response.setContentLength(conx.getContentLength());
		    	try (var in = conx.getInputStream()) {
		    		in.transferTo(response.getOutputStream());
		    	}
		    	response.flushBuffer();
	    	}
    	}
    	catch(Exception e) {
    		e.printStackTrace();
			throw e;
		}
    	
    }
}
