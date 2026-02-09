package com.github.exabrial.jca.uds.ra;

import javax.resource.spi.ActivationSpec;
import javax.resource.spi.InvalidPropertyException;
import javax.resource.spi.ResourceAdapter;

import lombok.Data;

@Data
public class UDSActivationSpec implements ActivationSpec {
	private ResourceAdapter resourceAdapter;

	// required
	private String socketLocation;

	// optional
	private Boolean appendNewline;
	private Integer maxPacketSize;
	private String newlineEscapeChar;
	private Boolean newlineMode;
	private String socketPermissions;

	@Override
	public void validate() throws InvalidPropertyException {
		if (socketLocation == null || socketLocation.isBlank()) {
			throw new InvalidPropertyException("socketLocation is required");
		}
		if (maxPacketSize != null && maxPacketSize <= 0) {
			throw new InvalidPropertyException("maxPacketSize must be positive");
		}
	}
}
