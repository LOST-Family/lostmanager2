package lostmanager.commands.coc.memberlist;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

import org.json.JSONObject;

import lostmanager.dbutil.Connection;

/**
 * Wo steckt ein eingetragenes Mitglied, das ingame nicht in seinem Clan ist?
 *
 * Anlass (10.12.2026): Die Mitgliederliste des Bots ({@code clan_members}) wird
 * nur über /addmember, /removemember und /transfermember gepflegt – einen
 * Austritt im Spiel bemerkt der Bot nicht. Im CWL-Monat stehen dann bei
 * /memberstatus ~80 Spieler unter „ingame nicht im Clan“, die nur in den
 * CWL-Nebenclans sind, und die rund 30 wirklich Gegangenen gehen darin unter.
 * Die Liste trennt deshalb nach Aufenthaltsort; wer in einem fremden Clan oder
 * ohne Clan ist, steht oben als Kandidat zum Austragen.
 */
public final class MitgliedOrt {

	public enum Art {
		/** In einem Nebenclan, der zu genau diesem Clan gehört (CWL-Ableger). */
		EIGENER_NEBENCLAN,
		/** In einem anderen LOST-Clan (Haupt- oder Nebenclan). */
		ANDERER_LOST_CLAN,
		/** In einem Clan, den der Bot nicht kennt. */
		FREMDER_CLAN,
		/** Ingame in keinem Clan. */
		OHNE_CLAN,
		/** Profil nicht abrufbar (gesperrt, gelöscht, API weg). */
		UNBEKANNT
	}

	/** Ergebnis: Art plus Anzeigename des Ortes (Clanname, sonst leer). */
	public record Ort(Art art, String clanName) {
	}

	/** LOST-Clans: Tag → Name, und für Nebenclans Tag → Hauptclan. */
	public record Familie(Map<String, String> namen, Map<String, String> gehoertZu) {
		public static Familie ausDatenbank() {
			Map<String, String> namen = new HashMap<>();
			Map<String, String> zu = new HashMap<>();
			try (PreparedStatement p = Connection.getConnection().prepareStatement("SELECT tag, name FROM clans");
					ResultSet rs = p.executeQuery()) {
				while (rs.next()) {
					namen.put(rs.getString(1), rs.getString(2));
				}
			} catch (SQLException e) {
				e.printStackTrace();
			}
			try (PreparedStatement p = Connection.getConnection()
					.prepareStatement("SELECT clan_tag, name, belongs_to FROM sideclans");
					ResultSet rs = p.executeQuery()) {
				while (rs.next()) {
					namen.putIfAbsent(rs.getString(1), rs.getString(2));
					if (rs.getString(3) != null) {
						zu.put(rs.getString(1), rs.getString(3));
					}
				}
			} catch (SQLException e) {
				e.printStackTrace();
			}
			return new Familie(namen, zu);
		}
	}

	private MitgliedOrt() {
	}

	/**
	 * Ordnet ein Spielerprofil ein.
	 *
	 * @param eigenerClan Tag des Clans, in dem der Spieler eingetragen ist
	 * @param profilJson  Antwort von /players/{tag}, {@code null} wenn nicht abrufbar
	 */
	public static Ort einordnen(String eigenerClan, String profilJson, Familie familie) {
		if (profilJson == null) {
			return new Ort(Art.UNBEKANNT, "");
		}
		JSONObject profil;
		try {
			profil = new JSONObject(profilJson);
		} catch (RuntimeException e) {
			return new Ort(Art.UNBEKANNT, "");
		}
		JSONObject clan = profil.optJSONObject("clan");
		if (clan == null || clan.optString("tag", "").isEmpty()) {
			return new Ort(Art.OHNE_CLAN, "");
		}
		String tag = clan.getString("tag");
		String name = familie.namen().getOrDefault(tag, clan.optString("name", tag));
		if (eigenerClan != null && eigenerClan.equals(familie.gehoertZu().get(tag))) {
			return new Ort(Art.EIGENER_NEBENCLAN, name);
		}
		if (familie.namen().containsKey(tag)) {
			return new Ort(Art.ANDERER_LOST_CLAN, name);
		}
		return new Ort(Art.FREMDER_CLAN, name);
	}

	/** Zeilenzusatz für die Anzeige, etwa „ → Lost 5 CWL 2“ oder „ → ohne Clan“. */
	public static String zusatz(Ort ort) {
		return switch (ort.art()) {
		case OHNE_CLAN -> " → ohne Clan";
		case UNBEKANNT -> " → Profil nicht abrufbar";
		default -> " → " + ort.clanName();
		};
	}
}
