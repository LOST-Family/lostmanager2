package lostmanager.util;

import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Role;

/**
 * Rolle zu einer ID, die aus der Datenbank kommt und fehlen kann.
 * {@code guild.getRoleById(null)} wirft (Checks.notEmpty) statt null zu liefern:
 * bei einem Clan ohne eingetragene Rolle – oder einem DB-Fehler beim Lesen –
 * starb /removemember & Co. mitten im Thread, nachdem die Datenbank schon
 * geändert war, und die Antwort blieb bei „denkt nach…“ (Review 09.12.2026).
 */
public final class DiscordRolle {

	private DiscordRolle() {
	}

	public static Role oderNull(Guild guild, String rollenId) {
		if (guild == null || rollenId == null || !rollenId.trim().matches("\\d{1,20}")) {
			return null;
		}
		return guild.getRoleById(rollenId.trim());
	}
}
