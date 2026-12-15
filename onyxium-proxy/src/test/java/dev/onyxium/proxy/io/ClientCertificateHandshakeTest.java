package dev.onyxium.proxy.io;

import static org.junit.Assert.assertTrue;

import java.net.InetSocketAddress;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.handler.codec.quic.QuicChannel;
import io.netty.handler.codec.quic.QuicClientCodecBuilder;
import io.netty.handler.codec.quic.QuicSslContextBuilder;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import dev.onyxium.proxy.OnyxiumProxy;
import dev.onyxium.proxy.auth.AuthConfiguration;
import dev.onyxium.proxy.auth.HytaleAuthenticationService;

public class ClientCertificateHandshakeTest {

	private static final InetSocketAddress BIND_ADDRESS = new InetSocketAddress("127.0.0.1", 0);

	private static final long TIMEOUT_SECONDS = 10;

	private static final long BUFFER_SIZE = 128 * 1024L;

	private NettyNetworkManager networkManager;

	private EventLoopGroup clientGroup;

	private Channel clientChannel;

	@Before
	public void startServer() {
		var auth = new AuthConfiguration(AuthConfiguration.SESSION_SERVICE, "test", null, null);
		this.networkManager = new NettyNetworkManager(BIND_ADDRESS, 1, UdpTransport.NIO,
				new HytaleAuthenticationService(auth), null, _ -> {
				});
		new OnyxiumProxy(this.networkManager).start();

		this.clientGroup = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
	}

	@After
	public void stopServer() {
		if (this.clientChannel != null) {
			this.clientChannel.close().syncUninterruptibly();
		}

		this.clientGroup.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
		this.networkManager.stop();
	}

	@Test
	public void clientWithoutCertificateIsRejected() throws Exception {
		QuicChannel quicChannel;
		try {
			quicChannel = connect();
		}
		catch (ExecutionException e) {
			return;
		}

		assertTrue("connection survived without a client certificate",
				quicChannel.closeFuture().await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
	}

	private QuicChannel connect() throws Exception {
		var sslContext = QuicSslContextBuilder.forClient()
			.applicationProtocols(this.networkManager.networkInfo().applicationProtocols().toArray(String[]::new))
			.trustManager(InsecureTrustManagerFactory.INSTANCE)
			.build();

		var codec = new QuicClientCodecBuilder().sslContext(sslContext)
			.maxIdleTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
			.initialMaxData(BUFFER_SIZE)
			.initialMaxStreamDataBidirectionalLocal(BUFFER_SIZE)
			.initialMaxStreamDataBidirectionalRemote(BUFFER_SIZE)
			.initialMaxStreamsBidirectional(4)
			.build();

		this.clientChannel = new Bootstrap().group(this.clientGroup)
			.channel(NioDatagramChannel.class)
			.handler(codec)
			.bind(0)
			.sync()
			.channel();

		return QuicChannel.newBootstrap(this.clientChannel)
			.streamHandler(new ChannelInboundHandlerAdapter())
			.remoteAddress(networkManager.boundAddress())
			.connect()
			.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

}
