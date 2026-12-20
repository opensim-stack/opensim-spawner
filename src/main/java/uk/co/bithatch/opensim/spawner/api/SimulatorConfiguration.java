package uk.co.bithatch.opensim.spawner.api;

import java.net.URL;

public interface SimulatorConfiguration {

	String getBaseHostName();

	URL getBaseURL();
	
	int getPublicPort();
}
