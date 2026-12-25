package lostmanager.util;

import java.awt.Color;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.components.ActionRow;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;

/**
 * Army-Links aus Clash of Clans lesbar machen (Pixel, 22.12.2026 – Ersatz fuer
 * ClashKing, das Mitte Januar abschaltet).
 *
 * Postet jemand einen Link wie
 * {@code https://link.clashofclans.com/de?action=CopyArmy&army=u10x0-2x3s1x9},
 * antwortet der Bot (ohne Ping) mit einer Uebersicht und einem Knopf, der die
 * Armee im Spiel kopiert. Eigene Umsetzung, kein fremder Code.
 *
 * Aufbau des army-Werts: Abschnitte mit Kennbuchstaben, Eintraege mit "-" getrennt.
 * u = Truppen, s = Zauber, i = Clanburg-Truppen, d = Clanburg-Zauber (je
 * "AnzahlxID"), h = Helden ("ID", optional "m<Modus>", "p<Pet>", "e<Ausr>_<Ausr>").
 * Spiel-IDs: Truppe 4000000+, Zauber 26000000+, Held 28000000+, Pet 73000000+,
 * Ausruestung 90000000+. Namen und Bilder kommen aus image_map.json.
 *
 * Abschaltbar mit ARMYLINK_AUS=1.
 */
public class ArmyLink extends ListenerAdapter {

	static final Pattern LINK = Pattern.compile(
			"https?://link\\.clashofclans\\.com/(?:[A-Za-z]{2}(?:[-_][A-Za-z]{2})?/?)?\\?action=CopyArmy&(?:amp;)?army=([hidusmpe0-9x_-]{1,1500})",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern ABSCHNITT = Pattern.compile("([hidus])([^hidus]*)");
	private static final Pattern HELD = Pattern.compile("^(\\d{1,4})(?:m(\\d{1,4}))?(?:p(\\d{1,4}))?(?:e(\\d{1,4}(?:_\\d{1,4}){0,3}))?$");
	private static final Pattern EINHEIT = Pattern.compile("^(\\d{1,4})x(\\d{1,4})$");
	static final int MAX_LINKS = 3;

	private static final Set<String> BELAGERUNG = Set.of("Wall Wrecker", "Battle Blimp", "Stone Slammer",
			"Siege Barracks", "Log Launcher", "Flame Flinger", "Battle Drill", "Troop Launcher");
	private static final Set<String> SUPER_OHNE_PRAEFIX = Set.of("Sneaky Goblin", "Rocket Balloon", "Inferno Dragon",
			"Ice Hound");

	private static final ExecutorService ARBEITER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "armylink");
		t.setDaemon(true);
		return t;
	});

	/** Ein Eintrag der Armee, schon mit Namen. */
	record Eintrag(int anzahl, String name, String icon) {
	}

	record Held(String name, String icon, String pet, String petIcon, List<String[]> ausruestung) {
	}

	/** Die gelesene Armee; leere Listen werden nicht angezeigt. */
	record Armee(String code, List<Eintrag> truppen, List<Eintrag> superTruppen, List<Eintrag> belagerung,
			List<Eintrag> zauber, List<Held> helden, List<Eintrag> cbTruppen, List<Eintrag> cbZauber) {
		boolean leer() {
			return truppen.isEmpty() && superTruppen.isEmpty() && belagerung.isEmpty() && zauber.isEmpty()
					&& helden.isEmpty() && cbTruppen.isEmpty() && cbZauber.isEmpty();
		}

		String kopierLink() {
			return "https://link.clashofclans.com/de?action=CopyArmy&army="
					+ URLEncoder.encode(code, StandardCharsets.UTF_8);
		}
	}

	/** Liefert zu einer Spiel-ID {Name, Bildpfad} oder null. */
	interface Nachschlag extends Function<Integer, String[]> {
	}

	static final Nachschlag IMAGE_MAP = id -> {
		String name = ImageMapCache.getName(String.valueOf(id));
		return name == null ? null : new String[] { name, ImageMapCache.getIconPath(String.valueOf(id)) };
	};

	/** Alle Army-Codes einer Nachricht (ohne Doppelte, hoechstens MAX_LINKS). */
	static List<String> findeCodes(String text) {
		Set<String> codes = new LinkedHashSet<>();
		if (text == null)
			return new ArrayList<>();
		Matcher m = LINK.matcher(text);
		while (m.find() && codes.size() < MAX_LINKS)
			codes.add(m.group(1).toLowerCase());
		return new ArrayList<>(codes);
	}

	/** Liest einen army-Wert; null, wenn er nicht dem Format entspricht. */
	static Armee lies(String code, Nachschlag nachschlag) {
		if (code == null || code.isEmpty())
			return null;
		Matcher m = ABSCHNITT.matcher(code);
		StringBuilder gesehen = new StringBuilder();
		List<Eintrag> truppen = new ArrayList<>(), superT = new ArrayList<>(), belagerung = new ArrayList<>(),
				zauber = new ArrayList<>(), cbT = new ArrayList<>(), cbZ = new ArrayList<>();
		List<Held> helden = new ArrayList<>();
		while (m.find()) {
			gesehen.append(m.group());
			char art = m.group(1).charAt(0);
			String rumpf = m.group(2);
			if (rumpf.isEmpty())
				return null;
			for (String teil : rumpf.split("-", -1)) {
				if (art == 'h') {
					Matcher h = HELD.matcher(teil);
					if (!h.matches())
						return null;
					String[] held = name(nachschlag, 28000000, h.group(1), "Held");
					String[] pet = h.group(3) == null ? null : name(nachschlag, 73000000, h.group(3), "Pet");
					List<String[]> aus = new ArrayList<>();
					if (h.group(4) != null)
						for (String e : h.group(4).split("_"))
							aus.add(name(nachschlag, 90000000, e, "Ausrüstung"));
					helden.add(new Held(held[0], held[1], pet == null ? null : pet[0], pet == null ? null : pet[1], aus));
				} else {
					Matcher e = EINHEIT.matcher(teil);
					if (!e.matches())
						return null;
					int anzahl = Integer.parseInt(e.group(1));
					if (anzahl < 1)
						return null;
					boolean zauberArt = art == 's' || art == 'd';
					String[] n = name(nachschlag, zauberArt ? 26000000 : 4000000, e.group(2), zauberArt ? "Zauber" : "Truppe");
					Eintrag eintrag = new Eintrag(anzahl, n[0], n[1]);
					switch (art) {
					case 's' -> zauber.add(eintrag);
					case 'i' -> cbT.add(eintrag);
					case 'd' -> cbZ.add(eintrag);
					default -> {
						if (BELAGERUNG.contains(n[0]))
							belagerung.add(eintrag);
						else if (n[0].startsWith("Super ") || SUPER_OHNE_PRAEFIX.contains(n[0]))
							superT.add(eintrag);
						else
							truppen.add(eintrag);
					}
					}
				}
			}
		}
		if (!gesehen.toString().equals(code))
			return null;
		Armee a = new Armee(code, truppen, superT, belagerung, zauber, helden, cbT, cbZ);
		return a.leer() ? null : a;
	}

	private static String[] name(Nachschlag nachschlag, int basis, String nummer, String art) {
		int id = basis + Integer.parseInt(nummer);
		String[] treffer = null;
		try {
			treffer = nachschlag.apply(id);
		} catch (RuntimeException e) {
			// Bildkarte nicht erreichbar: dann eben ohne Namen
		}
		if (treffer == null || treffer[0] == null || treffer[0].isEmpty())
			return new String[] { "Unbekannt (" + art + " " + nummer + ")", null };
		return treffer;
	}

	/** Baut die Antwort. emoji liefert zu (Bildpfad, Name) ein Emoji oder null. */
	static MessageEmbed embed(Armee a, String autor, java.util.function.BiFunction<String, String, String> emoji) {
		EmbedBuilder b = new EmbedBuilder().setTitle("Army-Link").setColor(new Color(0x2B6CB0));
		if (autor != null)
			b.setFooter("gepostet von " + autor);
		feld(b, "Truppen", a.truppen(), emoji);
		feld(b, "Supertruppen", a.superTruppen(), emoji);
		feld(b, "Belagerungsmaschinen", a.belagerung(), emoji);
		feld(b, "Zauber", a.zauber(), emoji);
		if (!a.helden().isEmpty()) {
			List<String> zeilen = new ArrayList<>();
			for (Held h : a.helden()) {
				StringBuilder z = new StringBuilder(mitEmoji(h.icon(), h.name(), emoji));
				if (h.pet() != null)
					z.append("\n- ").append(mitEmoji(h.petIcon(), h.pet(), emoji));
				for (String[] e : h.ausruestung())
					z.append("\n- ").append(mitEmoji(e[1], e[0], emoji));
				zeilen.add(z.toString());
			}
			feldDazu(b, "Helden", kuerzen(zeilen));
		}
		feld(b, "Clanburg – Truppen", a.cbTruppen(), emoji);
		feld(b, "Clanburg – Zauber", a.cbZauber(), emoji);
		return b.build();
	}

	private static void feld(EmbedBuilder b, String titel, List<Eintrag> liste,
			java.util.function.BiFunction<String, String, String> emoji) {
		if (liste.isEmpty())
			return;
		List<String> zeilen = new ArrayList<>();
		for (Eintrag e : liste)
			zeilen.add("`" + e.anzahl() + "x` " + mitEmoji(e.icon(), e.name(), emoji));
		feldDazu(b, titel, kuerzen(zeilen));
	}

	/** Ein Embed darf insgesamt hoechstens 6000 Zeichen haben; was nicht mehr passt, faellt weg. */
	static final int EMBED_GRENZE = 6000;
	private static final String GEKUERZT = "Nicht alles passt in eine Antwort – der Rest steht im Spiel.";

	private static void feldDazu(EmbedBuilder b, String titel, String text) {
		if (b.length() + titel.length() + text.length() + GEKUERZT.length() > EMBED_GRENZE) {
			b.setDescription(GEKUERZT);
			return;
		}
		b.addField(titel, text, false);
	}

	private static String mitEmoji(String icon, String name, java.util.function.BiFunction<String, String, String> emoji) {
		String e = (icon == null || emoji == null) ? null : emoji.apply(icon, name);
		return e == null ? name : e + " " + name;
	}

	/** Ein Embed-Feld darf hoechstens 1024 Zeichen haben. */
	static String kuerzen(List<String> zeilen) {
		StringBuilder s = new StringBuilder();
		for (int i = 0; i < zeilen.size(); i++) {
			String z = zeilen.get(i);
			String rest = "\n… " + (zeilen.size() - i) + " weitere";
			if (s.length() + z.length() + 1 + rest.length() > 1024) {
				s.append(rest);
				break;
			}
			if (s.length() > 0)
				s.append('\n');
			s.append(z);
		}
		return s.toString();
	}

	private static String emojiAusManager(String icon, String name) {
		try {
			return EmojiManager.getOrCreateEmoji(icon, name);
		} catch (Exception e) {
			return null;
		}
	}

	@Override
	public void onMessageReceived(MessageReceivedEvent event) {
		if ("1".equals(System.getenv("ARMYLINK_AUS")) || !event.isFromGuild() || event.getAuthor().isBot()
				|| event.isWebhookMessage())
			return;
		List<String> codes = findeCodes(event.getMessage().getContentRaw());
		if (codes.isEmpty())
			return;
		if (!event.getGuild().getSelfMember().hasPermission(event.getGuildChannel(),
				net.dv8tion.jda.api.Permission.MESSAGE_SEND, net.dv8tion.jda.api.Permission.MESSAGE_EMBED_LINKS))
			return;
		String autor = event.getMember() != null ? event.getMember().getEffectiveName() : event.getAuthor().getName();
		ARBEITER.submit(() -> {
			List<MessageEmbed> embeds = new ArrayList<>();
			List<Button> knoepfe = new ArrayList<>();
			int zeichen = 0;
			for (String code : codes) {
				Armee a = lies(code, IMAGE_MAP);
				if (a == null)
					continue;
				MessageEmbed e = embed(a, autor, ArmyLink::emojiAusManager);
				// Alle Embeds einer Nachricht zusammen hoechstens 6000 Zeichen, sonst lehnt Discord ab
				if (zeichen + e.getLength() > EMBED_GRENZE)
					break;
				zeichen += e.getLength();
				embeds.add(e);
				String link = a.kopierLink();
				if (link.length() <= 512)
					knoepfe.add(Button.link(link,
							codes.size() > 1 ? "Army " + (embeds.size()) + " kopieren" : "Army kopieren"));
			}
			if (embeds.isEmpty())
				return;
			MessageCreateBuilder nb = new MessageCreateBuilder().setEmbeds(embeds);
			if (!knoepfe.isEmpty())
				nb.setComponents(ActionRow.of(knoepfe));
			System.out.println("Army-Link umgewandelt in Kanal " + event.getChannel().getId() + " (" + embeds.size() + ")");
			event.getMessage().reply(nb.build()).mentionRepliedUser(false).queue(null,
					f -> System.err.println("Army-Link: Antwort gescheitert: " + f.getMessage()));
		});
	}
}
