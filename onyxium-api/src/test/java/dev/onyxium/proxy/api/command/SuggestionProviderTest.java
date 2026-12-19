package dev.onyxium.proxy.api.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

import dev.onyxium.proxy.api.command.CommandFixtures.PlayerSource;

public class SuggestionProviderTest {

	private final CommandDispatcher dispatcher = new CommandDispatcher();

	private final PlayerSource source = new PlayerSource(new HashSet<>(Set.of("visit")));

	private int calls;

	@Command(name = "visit", permission = "visit")
	public void visit(PlayerSource player, @Suggest(Destinations.class) String value) {
		throw new AssertionError();
	}

	@Command(name = "plain")
	public void plain(CommandSource caller, String value) {
		throw new AssertionError();
	}

	public final class Destinations implements SuggestionProvider {

		@Override
		public List<String> suggest(CommandSource caller) {
			assertThat(caller).isSameAs(source);
			calls++;
			return List.of("world" + calls);
		}

	}

	@Test
	public void bindsByParameterAndRechecksAccessAndRegistrationOnEachRequest() {
		dispatcher.suggestionProviders().register(Destinations.class, new Destinations());
		var registration = dispatcher.registerHandler(this);
		var commands = registration.commands();
		var plain = commands.getFirst().arguments().getFirst();
		var visit = commands.getLast().arguments().getFirst();
		assertThat(plain).isEqualTo(visit);
		assertThat(dispatcher.suggestionProvider(source, plain)).isEmpty();
		var provider = dispatcher.suggestionProvider(source, visit).orElseThrow();
		assertThat(provider.get()).containsExactly("world1");
		assertThat(provider.get()).containsExactly("world2");
		source.permissions().clear();
		assertThat(provider.get()).isEmpty();
		source.permissions().add("visit");
		registration.unregister();
		dispatcher.registerHandler(this);
		assertThat(provider.get()).isEmpty();
		assertThat(calls).isEqualTo(2);
	}

	@Test
	public void rejectsMissingProviderBeforePublishingAnyCommands() {
		assertThatIllegalArgumentException().isThrownBy(() -> dispatcher.registerHandler(new Invalid()))
			.withMessageContaining("Unregistered");
		assertThat(dispatcher.commands()).isEmpty();
	}

	@Test
	public void sharedProviderFollowsItsOwnerAcrossRegistrations() {
		var owner = new Object();
		var providers = dispatcher.suggestionProviders();
		providers.register(owner, Arenas.class, caller -> List.of("arena"));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> providers.register(Arenas.class, caller -> List.of("other")));
		var registration = dispatcher.registerHandler(new Standalone());
		var argument = registration.commands().getFirst().arguments().getFirst();
		var provider = dispatcher.suggestionProvider(source, argument).orElseThrow();
		assertThat(provider.get()).containsExactly("arena");
		dispatcher.unregister(owner);
		assertThat(provider.get()).isEmpty();
		providers.register(Arenas.class, caller -> List.of("replacement"));
		assertThat(provider.get()).containsExactly("replacement");
	}

	public static final class Standalone {

		@Command(name = "join")
		public void join(CommandSource caller, @Suggest(Arenas.class) String name) {
		}

	}

	public interface Arenas extends SuggestionProvider {

	}

	public static class Invalid {

		@Command(name = "valid")
		public void valid(CommandSource caller) {
		}

		@Command(name = "invalid")
		public void invalid(CommandSource caller, @Suggest(Unregistered.class) String value) {
		}

		public record Unregistered(String value) implements SuggestionProvider {
			@Override
			public List<String> suggest(CommandSource source) {
				return List.of(value);
			}
		}

	}

}
