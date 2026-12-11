package dev.onyxium.backend;

import java.lang.foreign.MemorySegment;
import java.time.Instant;

import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.Packet;
import com.hypixel.hytale.protocol.ProtocolSettings;
import com.hypixel.hytale.protocol.io.ChannelConnection;
import com.hypixel.hytale.protocol.packets.auth.AuthGrant;
import com.hypixel.hytale.protocol.packets.connection.ClientType;
import com.hypixel.hytale.protocol.packets.connection.Connect;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.auth.PlayerAuthentication;
import com.hypixel.hytale.server.core.auth.ServerAuthManager;
import com.hypixel.hytale.server.core.cosmetics.CosmeticsModule;
import com.hypixel.hytale.server.core.io.PacketHandler;
import com.hypixel.hytale.server.core.io.ProtocolVersion;
import com.hypixel.hytale.server.core.io.adapter.PacketFilter;
import com.hypixel.hytale.server.core.io.handlers.InitialPacketHandler;
import com.hypixel.hytale.server.core.io.handlers.SetupPacketHandler;
import com.hypixel.hytale.server.core.io.handlers.login.AuthenticationPacketHandler.AuthHandlerSupplier;
import com.hypixel.hytale.server.core.modules.i18n.I18nModule;
import com.hypixel.hytale.server.core.universe.Universe;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.forwarding.ForwardedIdentity;
import dev.onyxium.forwarding.ForwardingToken;

final class ForwardingFilter implements PacketFilter {

	private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

	private final @Nullable ForwardingToken tokens;

	private final ForwardingToken.ReplayGuard replays = new ForwardingToken.ReplayGuard();

	ForwardingFilter(@Nullable ForwardingToken tokens) {
		this.tokens = tokens;
	}

	/// Consume every initial packet, including rejected connections. Hytale continues
	/// normal packet handling if a filter returns false or lets an exception escape.
	@Override
	public boolean test(PacketHandler handler, Packet packet) {
		if (!(handler instanceof InitialPacketHandler))
			return false;

		var channel = handler.getChannel();
		try {
			if (tokens == null || !(packet instanceof Connect connect) || connect.clientType == null) {
				channel.closeConnection();
				return true;
			}
			if (!ProtocolSettings.validateCrc(connect.protocolCrc)) {
				channel.disconnect(
						Message.raw("Backend and proxy Hytale protocol versions differ.").getFormattedMessage());
				return true;
			}

			var identity = verifyForwarding(channel, connect);
			if (identity == null)
				channel.closeConnection();
			else
				beginSetup(channel, connect, identity);
		}
		catch (Exception exception) {
			channel.closeConnection();
			// Exception messages can contain packet data, including the signed token.
			var trace = exception.getStackTrace();
			LOGGER.atSevere()
				.log("Unexpected forwarding failure (%s) at %s", exception.getClass().getName(),
						trace.length == 0 ? "unknown" : trace[0]);
		}
		return true;
	}

	private @Nullable ForwardedIdentity verifyForwarding(ChannelConnection channel, Connect connect) {
		var clientCertificate = channel.getClientCertificate();
		var serverFingerprint = ServerAuthManager.getInstance().getServerCertificateFingerprint();
		if (connect.identityToken == null || clientCertificate == null || serverFingerprint == null)
			return null;

		var clientFingerprint = ForwardingToken.fingerprint(clientCertificate);
		var payload = unsignedPayload(connect);
		var now = Instant.now();
		try {
			var claims = tokens.verify(connect.identityToken, clientFingerprint, serverFingerprint, payload, now);
			return replays.accept(claims, now) ? claims.identity() : null;
		}
		catch (IllegalArgumentException invalidToken) {
			return null;
		}
	}

	private void beginSetup(ChannelConnection channel, Connect connect, ForwardedIdentity identity) {
		var server = HytaleServer.get();
		if (!server.isBooted() || server.isShuttingDown()) {
			channel.disconnect(Message.raw("Backend is not ready.").getFormattedMessage());
			return;
		}

		var maxPlayers = server.getConfig().getMaxPlayers();
		if (connect.clientType == ClientType.Game && maxPlayers > 0 && Universe.get().getPlayerCount() >= maxPlayers) {
			channel.disconnect(Message.translation("client.general.disconnect.serverFull").getFormattedMessage());
			return;
		}

		var auth = createAuthentication(connect, identity);
		if (auth == null) {
			channel.closeConnection();
			return;
		}

		// Hytale's editor handler performs its own access and asset permission checks.
		AuthHandlerSupplier handler = switch (connect.clientType) {
			case Game -> SetupPacketHandler::new;
			case Editor -> InitialPacketHandler.EDITOR_PACKET_HANDLER_SUPPLIER;
		};
		if (handler == null) {
			channel
				.disconnect(Message.translation("client.general.disconnect.editorNotSupported").getFormattedMessage());
			return;
		}
		var forwarded = new ForwardedChannelConnection(channel, identity.address());
		var language = I18nModule.get().resolveLanguage(connect.language);
		var setup = handler.create(forwarded, new ProtocolVersion(connect.protocolCrc), language, auth);

		// Either handler can send packets as soon as it's registered.
		channel.writeAndFlush(new AuthGrant(tokens.acknowledgement(connect.identityToken), null));
		channel.setChannelHandler(setup);
	}

	private static @Nullable PlayerAuthentication createAuthentication(Connect connect, ForwardedIdentity identity) {
		var source = connect.referralSource;
		if (connect.referralData != null && (source == null || source.host == null || source.host.isBlank()))
			return null;

		var auth = new PlayerAuthentication(identity.uuid(), identity.username());
		auth.setReferralData(connect.referralData);
		auth.setReferralSource(source);

		if (identity.skin() != null && !identity.skin().isEmpty()) {
			var cosmetics = CosmeticsModule.get();
			var skin = cosmetics.parseSkinFromJson(identity.skin());
			if (skin == null)
				return null;
			try {
				cosmetics.validateSkin(skin);
			}
			catch (CosmeticsModule.InvalidSkinException invalidSkin) {
				return null;
			}
			auth.setSkin(skin);
		}
		return auth;
	}

	/// Verify the same bytes the proxy signed before adding the token.
	static byte[] unsignedPayload(Connect connect) {
		var copy = new Connect(connect);
		copy.identityToken = null;
		var bytes = new byte[copy.computeSize()];
		copy.serialize(MemorySegment.ofArray(bytes), 0);
		return bytes;
	}

}
