package com.github.exabrial.jca.uds.ra;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.HashSet;
import java.util.Set;

import javax.resource.spi.endpoint.MessageEndpointFactory;
import javax.resource.spi.work.Work;
import javax.resource.spi.work.WorkManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString
@EqualsAndHashCode
public class UDSWorker implements Work {
	private static final Logger log = LoggerFactory.getLogger(UDSWorker.class);
	private final WorkManager workManager;
	private final MessageEndpointFactory messageEndpointFactory;
	private final String socketLocation;
	private final int maxPacketSize;
	private final boolean appendNewline;
	private final String newlineEscapeChar;
	private final boolean newlineMode;
	private final String socketPermissions;
	private volatile Thread runThread;
	private volatile ServerSocketChannel serverChannel;

	public UDSWorker(final WorkManager workManager, final MessageEndpointFactory messageEndpointFactory, final int maxPacketSize,
			final String socketLocation, final boolean appendNewline, final String newlineEscapeChar, final boolean newlineMode,
			final String socketPermissions) {
		this.workManager = workManager;
		this.messageEndpointFactory = messageEndpointFactory;
		this.socketLocation = socketLocation;
		this.maxPacketSize = maxPacketSize;
		this.appendNewline = appendNewline;
		this.newlineEscapeChar = newlineEscapeChar;
		this.newlineMode = newlineMode;
		this.socketPermissions = socketPermissions;
	}

	@Override
	public void run() {
		final Path socketPath = Path.of(socketLocation);
		try {
			log.info("run() binding UDS Listener on:{} newlineMode:{}", socketLocation, newlineMode);
			Files.createDirectories(socketPath.getParent());
			Files.deleteIfExists(socketPath);

			final UnixDomainSocketAddress address = UnixDomainSocketAddress.of(socketPath);
			serverChannel = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(address);
			Files.setPosixFilePermissions(socketPath, parseNumericPermissions(socketPermissions));
			runThread = Thread.currentThread();
			while (!Thread.interrupted()) {
				final SocketChannel clientChannel = serverChannel.accept();
				log.trace("run() connect:{}", clientChannel.getRemoteAddress());
				try {
					workManager.scheduleWork(new UDSClientWorker(messageEndpointFactory, maxPacketSize, clientChannel, appendNewline,
							newlineEscapeChar, newlineMode));
				} catch (final Exception e) {
					log.error("run() error occured during lifecycle", e);
					try {
						clientChannel.close();
					} catch (final IOException ioe) {
						log.warn("run() additionally caught ioe while closing clientChannel", ioe);
					}
				}
			}
		} catch (final ClosedChannelException cce) {
			log.info("run() ClosedChannelException signal caught, ceasing operation.");
			log.trace("run() note this is just here for completeness, this is a normal signal during termination", cce);
		} catch (final IOException ioe) {
			log.error("run() caught ioe, rethrowing", ioe);
			throw new RuntimeException(ioe);
		} finally {
			try {
				if (serverChannel != null) {
					serverChannel.close();
				}
			} catch (final IOException ioe) {
				log.warn("run() caught ioe while invoking serverChannel.close()", ioe);
			} finally {
				serverChannel = null;
				runThread = null;
				try {
					Files.deleteIfExists(socketPath);
				} catch (final IOException ioe) {
					log.warn("run() caught ioe while deleting socket, no further action taken", ioe);
				}
			}
		}
		log.info("run() UDS listener stopped");
	}

	@Override
	public void release() {
		if (runThread != null) {
			log.info("release() signaling for UDS Listener thread to stop:{}", runThread);
			runThread.interrupt();
			runThread = null;
			try {
				if (serverChannel != null) {
					serverChannel.close();
				}
			} catch (final IOException ioe) {
				log.warn("release() caught ioe while invoking serverChannel.close()", ioe);
			}
		}
	}

	private static Set<PosixFilePermission> parseNumericPermissions(final String mode) {
		final PosixFilePermission[][] mapping = {
				{ PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE },
				{ PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE },
				{ PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE } };
		final Set<PosixFilePermission> permissions = new HashSet<>();
		for (int i = 0; i < 3; i++) {
			final int digit = mode.charAt(i) - '0';
			if ((digit & 4) != 0) {
				permissions.add(mapping[i][0]);
			}
			if ((digit & 2) != 0) {
				permissions.add(mapping[i][1]);
			}
			if ((digit & 1) != 0) {
				permissions.add(mapping[i][2]);
			}
		}
		return permissions;
	}
}
