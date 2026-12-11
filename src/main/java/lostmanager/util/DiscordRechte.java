package lostmanager.util;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;

/**
 * Was ein Aufrufer in Discord selbst darf - für Befehle, die der Bot mit seinen
 * eigenen (Administrator-)Rechten ausführt und die deshalb nicht mehr zeigen oder
 * vergeben dürfen, als der Aufrufer selbst könnte (11.12.2026).
 */
public final class DiscordRechte {

	private DiscordRechte() {
	}

	/**
	 * Ob {@code m} die Nachrichten in {@code kanal} lesen kann: Kanal sehen und
	 * Verlauf lesen, bei privaten Threads zusätzlich Mitglied des Threads oder
	 * „Threads verwalten“ am Elternkanal. Kanäle anderer Server und DMs nie.
	 */
	public static boolean siehtKanal(Member m, GuildChannel kanal) {
		if (m == null || kanal == null) {
			return false;
		}
		if (!kanal.getGuild().getId().equals(m.getGuild().getId())) {
			return false;
		}
		if (!m.hasPermission(kanal, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY)) {
			return false;
		}
		if (kanal instanceof ThreadChannel thread && !thread.isPublic()) {
			return m.hasPermission(thread.getParentChannel(), Permission.MANAGE_THREADS)
					|| thread.getThreadMemberById(m.getId()) != null;
		}
		return true;
	}

	/**
	 * Ob {@code m} die Nachrichten im Kanal {@code kanalId} (aus einem
	 * Nachrichtenlink) lesen darf.
	 *
	 * @return null wenn ja oder wenn die ID/der Kanal ohnehin ungültig ist (das melden
	 *         die Befehle selbst, ohne etwas preiszugeben), sonst die Fehlermeldung
	 */
	public static String nachrichtVerweigert(Member m, String kanalId) {
		if (kanalId == null || !kanalId.matches("\\d{1,20}")) {
			return null;
		}
		MessageChannelUnion kanal = MessageUtil.getChannelById(kanalId);
		if (kanal == null) {
			return null;
		}
		if (!(kanal instanceof GuildChannel gk) || !siehtKanal(m, gk)) {
			return "Du kannst den Kanal dieser Nachricht nicht sehen.";
		}
		return null;
	}

	/**
	 * Ob {@code m} die Rolle {@code r} in Discord selbst vergeben dürfte: Recht
	 * „Rollen verwalten“ und die Rolle liegt unter seiner höchsten Rolle (der
	 * Serverbesitzer darf alles). Dazu muss der Bot sie vergeben können.
	 *
	 * @return null wenn ja, sonst die Fehlermeldung (Rolle als Erwähnung im Embed,
	 *         pingt nicht)
	 */
	public static String rolleVerweigert(Member m, Role r, Member bot) {
		if (m == null) {
			return "Dieser Befehl geht nur auf dem Server.";
		}
		if (r == null) {
			return "Rolle nicht gefunden.";
		}
		if (!r.getGuild().getId().equals(m.getGuild().getId())) {
			return "Die Rolle gehört zu einem anderen Server.";
		}
		if (r.isPublicRole() || r.isManaged()) {
			return "Die Rolle " + r.getAsMention() + " kann niemand von Hand vergeben.";
		}
		if (!m.hasPermission(Permission.MANAGE_ROLES)) {
			return "Dir fehlt in Discord das Recht „Rollen verwalten“.";
		}
		if (!m.canInteract(r)) {
			return "Die Rolle " + r.getAsMention() + " liegt nicht unter deiner höchsten Rolle.";
		}
		if (bot != null && !bot.canInteract(r)) {
			return "Der Bot kann die Rolle " + r.getAsMention() + " nicht vergeben (liegt über seiner höchsten Rolle).";
		}
		return null;
	}
}
