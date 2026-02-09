package com.github.exabrial.jca.uds;

public interface UDSMessageListener {
	byte[] onPacket(byte[] payload);
}
