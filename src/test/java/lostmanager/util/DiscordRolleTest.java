package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Review 09.12.2026: getRoleById(null) wirft – /removemember hing danach. */
class DiscordRolleTest {

	@Test
	void fehlendeIdOhneGuildZugriff() {
		// guild null: würde bei jedem Zugriff eine NPE werfen – also wird sie nie angefasst.
		assertNull(DiscordRolle.oderNull(null, "123"));
		assertNull(DiscordRolle.oderNull(null, null));
	}

	@Test
	void ungueltigeIdsWerdenNieAnJdaGereicht() throws Exception {
		net.dv8tion.jda.api.entities.Guild attrappe = (net.dv8tion.jda.api.entities.Guild) java.lang.reflect.Proxy
				.newProxyInstance(getClass().getClassLoader(),
						new Class<?>[] { net.dv8tion.jda.api.entities.Guild.class }, (p, m, a) -> {
							throw new AssertionError("getRoleById darf mit ungültiger ID nicht aufgerufen werden");
						});
		assertNull(DiscordRolle.oderNull(attrappe, null));
		assertNull(DiscordRolle.oderNull(attrappe, ""));
		assertNull(DiscordRolle.oderNull(attrappe, "  "));
		assertNull(DiscordRolle.oderNull(attrappe, "keine-id"));
	}
}
