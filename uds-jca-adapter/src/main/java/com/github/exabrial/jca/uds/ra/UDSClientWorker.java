package com.github.exabrial.jca.uds.ra;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;

import javax.resource.spi.endpoint.MessageEndpoint;
import javax.resource.spi.endpoint.MessageEndpointFactory;
import javax.resource.spi.work.Work;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.exabrial.jca.uds.UDSMessageListener;

import lombok.EqualsAndHashCode;
import lombok.ToString;

@ToString
@EqualsAndHashCode
public class UDSClientWorker implements Work {
	private static final Logger log = LoggerFactory.getLogger(UDSClientWorker.class);
	private static final String TARGET_METHOD_NAME = "onPacket";
	private static final Method TARGET_METHOD;
	private final MessageEndpointFactory messageEndpointFactory;
	private final SocketChannel clientChannel;
	private volatile Thread invokingThread;
	private final int maxPacketSize;
	private final boolean appendNewline;
	private final String newlineEscapeChar;
	private final boolean newlineMode;

	static {
		try {
			TARGET_METHOD = UDSMessageListener.class.getMethod(TARGET_METHOD_NAME, byte[].class);
		} catch (NoSuchMethodException | SecurityException e) {
			throw new RuntimeException(e);
		}
	}

	public UDSClientWorker(final MessageEndpointFactory messageEndpointFactory, final int maxPacketSize,
			final SocketChannel clientChannel, final boolean appendNewline, final String newlineEscapeChar, final boolean newlineMode) {
		this.messageEndpointFactory = messageEndpointFactory;
		this.maxPacketSize = maxPacketSize;
		this.clientChannel = clientChannel;
		this.appendNewline = appendNewline;
		this.newlineEscapeChar = newlineEscapeChar;
		this.newlineMode = newlineMode;
	}

	@Override
	public void run() {
		invokingThread = Thread.currentThread();
		try {
			if (newlineMode) {
				runNewlineMode();
			} else {
				runPacketMode();
			}
		} finally {
			invokingThread = null;
			try {
				if (clientChannel != null) {
					clientChannel.close();
				}
			} catch (final Exception e) {
				log.error("closeChannel() error occured while invoking clientChannel.close()", e);
			}
		}
	}

	private void runPacketMode() {
		try {
			final ByteBuffer readBuffer = ByteBuffer.allocate(maxPacketSize);
			boolean overflow = false;
			boolean reading = true;
			while (reading) {
				final int bytesRead = clientChannel.read(readBuffer);
				if (bytesRead == -1) {
					reading = false;
				} else if (!readBuffer.hasRemaining()) {
					overflow = true;
					reading = false;
				}
			}
			if (overflow) {
				log.error("runPacketMode() payload exceeds maxPacketSize:{}", maxPacketSize);
			} else {
				readBuffer.flip();
				final byte[] packet = new byte[readBuffer.remaining()];
				readBuffer.get(packet);
				final byte[] reply = dispatch(packet);
				if (reply != null) {
					writeReply(reply);
				}
			}
		} catch (final IOException ioe) {
			log.error("runPacketMode() error occured", ioe);
		}
	}

	private void runNewlineMode() {
		final ByteBuffer readBuffer = ByteBuffer.allocate(maxPacketSize);
		final ByteArrayOutputStream lineBuilder = new ByteArrayOutputStream();
		boolean connected = true;
		while (!Thread.interrupted() && connected) {
			try {
				readBuffer.clear();
				final int bytesRead = clientChannel.read(readBuffer);
				if (bytesRead == -1) {
					log.trace("runNewlineMode() client disconnected");
					connected = false;
				} else {
					readBuffer.flip();
					while (readBuffer.hasRemaining()) {
						final byte b = readBuffer.get();
						if (b == '\n') {
							final byte[] line = lineBuilder.toByteArray();
							lineBuilder.reset();
							final byte[] reply = dispatch(line);
							if (reply != null) {
								writeReply(reply);
							}
						} else {
							lineBuilder.write(b);
						}
					}
				}
			} catch (final IOException ioe) {
				log.trace("runNewlineMode() ioe, client likely disconnected", ioe);
				connected = false;
			}
		}
	}

	private void writeReply(final byte[] reply) throws IOException {
		Thread.interrupted();
		final byte[] replyBytes;
		if (newlineEscapeChar != null) {
			replyBytes = new String(reply, StandardCharsets.UTF_8).replace("\n", newlineEscapeChar).getBytes(StandardCharsets.UTF_8);
		} else {
			replyBytes = reply;
		}
		if (appendNewline) {
			final ByteBuffer replyBuffer = ByteBuffer.allocate(replyBytes.length + 1);
			replyBuffer.put(replyBytes);
			replyBuffer.put((byte) '\n');
			replyBuffer.flip();
			writeFully(clientChannel, replyBuffer);
		} else {
			writeFully(clientChannel, ByteBuffer.wrap(replyBytes));
		}
	}

	private byte[] dispatch(final byte[] packet) {
		MessageEndpoint messageEndpoint = null;
		byte[] reply = null;
		try {
			log.trace("dispatch() packetLength:{}", packet.length);
			messageEndpoint = messageEndpointFactory.createEndpoint(null);
			messageEndpoint.beforeDelivery(TARGET_METHOD);
			try {
				final UDSMessageListener messageListener = (UDSMessageListener) messageEndpoint;
				reply = messageListener.onPacket(packet);
				log.trace("dispatch() replyLength:{}", reply != null ? reply.length : 0);
			} finally {
				messageEndpoint.afterDelivery();
			}
		} catch (final Exception e) {
			log.error("dispatch() error occured while handling packet, replyLength:{}", reply != null ? reply.length : 0, e);
		} finally {
			try {
				if (messageEndpoint != null) {
					messageEndpoint.release();
				}
			} catch (final Exception e) {
				log.error("releaseEndpoint() error occured while invoking messageEndpoint.release()", e);
			}
		}
		return reply;
	}

	private static void writeFully(final SocketChannel channel, final ByteBuffer buffer) throws IOException {
		while (buffer.hasRemaining()) {
			channel.write(buffer);
		}
	}

	@Override
	public void release() {
		if (invokingThread != null) {
			log.trace("release() interuppting invokingThread:{}...", invokingThread.getName());
			invokingThread.interrupt();
		}
	}
}
