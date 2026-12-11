package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.User;

/**
 * Gemeinsamer Timeout von Phishing-Falle und /spam (11.12.2026): ohne Recht oder
 * gegen Höhere meldet er false und schickt keinen Request ab.
 */
class PhishTrapTimeoutTest {

	private static <T> T attrappe(Class<T> typ, java.lang.reflect.InvocationHandler h) {
		return typ.cast(Proxy.newProxyInstance(PhishTrapTimeoutTest.class.getClassLoader(), new Class<?>[] { typ }, h));
	}

	private static Member ziel(boolean botDarfModerieren, boolean botStehtUeber) {
		User user = attrappe(User.class, (p, m, a) -> m.getName().equals("getName") ? "spammer" : null);
		Member[] ziel = new Member[1];
		Member self = attrappe(Member.class, (p, m, a) -> switch (m.getName()) {
		case "hasPermission" -> botDarfModerieren;
		case "canInteract" -> botStehtUeber;
		default -> throw new AssertionError("unerwartet: " + m.getName());
		});
		Guild guild = attrappe(Guild.class, (p, m, a) -> {
			if (m.getName().equals("getSelfMember"))
				return self;
			throw new AssertionError("unerwartet: " + m.getName());
		});
		ziel[0] = attrappe(Member.class, (p, m, a) -> switch (m.getName()) {
		case "getGuild" -> guild;
		case "getUser" -> user;
		// timeoutFor würde einen echten Request bauen – darf hier nie kommen
		default -> throw new AssertionError("unerwartet: " + m.getName());
		});
		return ziel[0];
	}

	@Test
	void ohneModerierRechtKeinTimeout() throws Exception {
		assertFalse(PhishTrap.timeout(ziel(false, true), "Grund", "Probe").get(1, TimeUnit.SECONDS));
	}

	@Test
	void gegenHoehereKeinTimeout() throws Exception {
		assertFalse(PhishTrap.timeout(ziel(true, false), "Grund", "Probe").get(1, TimeUnit.SECONDS));
	}
}
