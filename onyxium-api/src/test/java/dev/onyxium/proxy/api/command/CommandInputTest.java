package dev.onyxium.proxy.api.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.Test;

public class CommandInputTest {

	@Test
	public void handlesQuotesAndEscapesWithinWords() {
		var input = new CommandInput(" /foo\tLet's '世界 👋' pre\"hello world\"tail \"a\\\"b\" \\\\path");

		assertThat(input.read().value()).isEqualTo("foo");
		assertThat(input.read().value()).isEqualTo("Let's");
		assertThat(input.read().value()).isEqualTo("世界 👋");
		assertThat(input.read().value()).isEqualTo("prehello worldtail");
		assertThat(input.read().value()).isEqualTo("a\"b");
		assertThat(input.read().value()).isEqualTo("\\path");
		assertThat(input.read()).isNull();
	}

	@Test
	public void rejectsIncompleteQuotedTokensAndEscapes() {
		assertThatIllegalArgumentException().isThrownBy(new CommandInput("'unfinished")::read);
		assertThatIllegalArgumentException().isThrownBy(new CommandInput("tail\\")::read);
	}

	@Test
	public void greedyTailRetainsRawTextAfterLookahead() {
		var input = new CommandInput(" /foo bar   a  \"quoted value\" \\text  ");
		input.read();
		input.read();
		input.peek();

		assertThat(input.remaining()).isEqualTo("a  \"quoted value\" \\text  ");
		assertThat(input.read()).isNull();
	}

}
