package uk.co.bithatch.opensim.spawner.api;

import java.net.MalformedURLException;
import java.net.URL;

public interface SimulatorConfiguration {
	
	boolean isHypergridEnabled();

	void enableHypergrid();

	void validateHypergridConfiguration();

	String getBaseHostName();

	URL getBaseURL();
	
	int getPublicPort();

	default URL getPublicURL() {

		
		try {
			var baseURL = getBaseURL();
			return new URL(baseURL.getProtocol(), baseURL.getHost(), getPublicPort(), baseURL.getFile());
		} catch (MalformedURLException e) {
			throw new IllegalStateException("Failed to construct public URL for simulator " + getBaseHostName()+ ".", e);
		}
	}
}