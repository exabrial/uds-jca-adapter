package com.github.exabrial.jca.uds.ra;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.resource.ResourceException;
import javax.resource.spi.ActivationSpec;
import javax.resource.spi.BootstrapContext;
import javax.resource.spi.ResourceAdapter;
import javax.resource.spi.endpoint.MessageEndpointFactory;
import javax.resource.spi.work.WorkManager;
import javax.transaction.xa.XAResource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString
@EqualsAndHashCode
public class UDSResourceAdapter implements ResourceAdapter {
	private static final Logger log = LoggerFactory.getLogger(UDSResourceAdapter.class);

	public static final int DEFAULT_MAX_PACKET_SIZE = 32768;
	public static final String DEFAULT_NEWLINE_ESCAPE_CHAR = "\\n";
	public static final String DEFAULT_SOCKET_PERMISSIONS = "770";

	private Boolean appendNewline;
	private Integer maxPacketSize;
	private String newlineEscapeChar;
	private String socketPermissions;
	private WorkManager workManager;
	private final Map<MessageEndpointFactory, UDSWorker> workers = new ConcurrentHashMap<>();

	@Override
	public void start(final BootstrapContext bootstrapContext) {
		workManager = bootstrapContext.getWorkManager();
	}

	@Override
	public void endpointActivation(final MessageEndpointFactory messageEndpointFactory, final ActivationSpec activationSpec)
			throws ResourceException {
		if (activationSpec instanceof final UDSActivationSpec udsSpec) {
			final String socketLocation = udsSpec.getSocketLocation();
			final boolean effectiveNewlineMode = Boolean.TRUE.equals(udsSpec.getNewlineMode());
			final boolean effectiveAppendNewline = resolveAppendNewline(udsSpec, effectiveNewlineMode);
			final int effectiveMaxPacketSize = resolveMaxPacketSize(udsSpec);
			final String effectiveNewlineEscapeChar = resolveNewlineEscapeChar(udsSpec, effectiveNewlineMode);
			final String effectiveSocketPermissions = resolveSocketPermissions(udsSpec);
			log.info(
					"endpointActivation() socketLocation:{} appendNewline:{} maxPacketSize:{} newlineEscapeChar:{} newlineMode:{} socketPermissions:{}",
					socketLocation, effectiveAppendNewline, effectiveMaxPacketSize, effectiveNewlineEscapeChar, effectiveNewlineMode,
					effectiveSocketPermissions);
			final UDSWorker udsWorker = new UDSWorker(workManager, messageEndpointFactory, effectiveMaxPacketSize, socketLocation,
					effectiveAppendNewline, effectiveNewlineEscapeChar, effectiveNewlineMode, effectiveSocketPermissions);
			workers.put(messageEndpointFactory, udsWorker);
			workManager.scheduleWork(udsWorker);
		} else {
			throw new ResourceException("Unsupported ActivationSpec type:" + activationSpec.getClass().getName());
		}
	}

	@Override
	public void endpointDeactivation(final MessageEndpointFactory messageEndpointFactory, final ActivationSpec activationSpec) {
		final UDSWorker udsWorker = workers.remove(messageEndpointFactory);
		if (udsWorker != null) {
			udsWorker.release();
		}
	}

	@Override
	public void stop() {
		for (final UDSWorker udsWorker : workers.values()) {
			udsWorker.release();
		}
		workers.clear();
	}

	@Override
	public XAResource[] getXAResources(final ActivationSpec[] activationSpecs) throws ResourceException {
		return new XAResource[0];
	}

	private boolean resolveAppendNewline(final UDSActivationSpec udsSpec, final boolean effectiveNewlineMode) {
		final boolean result;
		if (udsSpec.getAppendNewline() != null) {
			result = udsSpec.getAppendNewline();
		} else if (appendNewline != null) {
			result = appendNewline;
		} else {
			result = effectiveNewlineMode;
		}
		return result;
	}

	private int resolveMaxPacketSize(final UDSActivationSpec udsSpec) {
		final int result;
		if (udsSpec.getMaxPacketSize() != null) {
			result = udsSpec.getMaxPacketSize();
		} else if (maxPacketSize != null) {
			result = maxPacketSize;
		} else {
			result = DEFAULT_MAX_PACKET_SIZE;
		}
		return result;
	}

	private String resolveNewlineEscapeChar(final UDSActivationSpec udsSpec, final boolean effectiveNewlineMode) {
		final String result;
		if (udsSpec.getNewlineEscapeChar() != null) {
			result = udsSpec.getNewlineEscapeChar();
		} else if (newlineEscapeChar != null) {
			result = newlineEscapeChar;
		} else if (effectiveNewlineMode) {
			result = DEFAULT_NEWLINE_ESCAPE_CHAR;
		} else {
			result = null;
		}
		return result;
	}

	private String resolveSocketPermissions(final UDSActivationSpec udsSpec) {
		final String result;
		if (udsSpec.getSocketPermissions() != null) {
			result = udsSpec.getSocketPermissions();
		} else if (socketPermissions != null) {
			result = socketPermissions;
		} else {
			result = DEFAULT_SOCKET_PERMISSIONS;
		}
		return result;
	}
}
