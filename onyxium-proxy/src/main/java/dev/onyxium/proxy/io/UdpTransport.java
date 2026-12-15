package dev.onyxium.proxy.io;

import java.io.IOException;
import java.net.StandardSocketOptions;
import java.nio.channels.DatagramChannel;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.ChannelOption;
import io.netty.channel.IoHandlerFactory;
import io.netty.channel.epoll.Epoll;
import io.netty.channel.epoll.EpollChannelOption;
import io.netty.channel.epoll.EpollDatagramChannel;
import io.netty.channel.epoll.EpollIoHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioChannelOption;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.channel.unix.Socket;
import org.jetbrains.annotations.ApiStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.onyxium.proxy.config.ProxyConfiguration;
import dev.onyxium.proxy.lifecycle.LifecycleException;

@ApiStatus.Internal
public enum UdpTransport {

	NIO, EPOLL;

	private static final Logger LOGGER = LoggerFactory.getLogger(UdpTransport.class);

	public static UdpTransport select(ProxyConfiguration.Transport preference) {
		if (preference == ProxyConfiguration.Transport.NIO)
			return NIO;
		if (preference == ProxyConfiguration.Transport.AUTO && !"Linux".equalsIgnoreCase(System.getProperty("os.name")))
			return NIO;

		if (Epoll.isAvailable())
			return EPOLL;

		var cause = Epoll.unavailabilityCause();
		if (preference == ProxyConfiguration.Transport.EPOLL)
			throw new LifecycleException("listener.transport requires epoll but it is unavailable: " + cause, cause);
		LOGGER.warn("Epoll is unavailable ({}). Using NIO.", cause.toString());
		return NIO;
	}

	IoHandlerFactory ioHandler() {
		return this == EPOLL ? EpollIoHandler.newFactory() : NioIoHandler.newFactory();
	}

	public Bootstrap bootstrap() {
		return new Bootstrap().channel(this == EPOLL ? EpollDatagramChannel.class : NioDatagramChannel.class);
	}

	ChannelOption<Boolean> reusePort() {
		return this == EPOLL ? EpollChannelOption.SO_REUSEPORT
				: NioChannelOption.of(StandardSocketOptions.SO_REUSEPORT);
	}

	void probePortSharing() throws IOException {
		if (this == NIO) {
			try (var socket = DatagramChannel.open()) {
				socket.setOption(StandardSocketOptions.SO_REUSEPORT, true);
			}
			return;
		}

		var socket = Socket.newSocketDgram();
		try {
			socket.setReusePort(true);
		}
		finally {
			socket.close();
		}
	}

}
