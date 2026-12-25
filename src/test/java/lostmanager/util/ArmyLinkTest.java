package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.dv8tion.jda.api.entities.MessageEmbed;

class ArmyLinkTest {

	private static final Map<Integer, String> NAMEN = Map.ofEntries(Map.entry(4000000, "Barbarian"),
			Map.entry(4000003, "Giant"), Map.entry(4000026, "Super Barbarian"), Map.entry(4000058, "Ice Hound"),
			Map.entry(4000051, "Wall Wrecker"), Map.entry(4000062, "Electro Titan"),
			Map.entry(26000000, "Lightning Spell"), Map.entry(26000002, "Rage Spell"),
			Map.entry(28000000, "Barbarian King"), Map.entry(28000001, "Archer Queen"),
			Map.entry(73000000, "L.A.S.S.I"), Map.entry(90000000, "Barbarian Puppet"),
			Map.entry(90000001, "Rage Vial"));

	private static final ArmyLink.Nachschlag N = id -> NAMEN.containsKey(id)
			? new String[] { NAMEN.get(id), "/bild/" + id + ".png" }
			: null;

	@Test
	void findetLinksInText() {
		String t = "nehmt die hier https://link.clashofclans.com/de?action=CopyArmy&army=u10x0-2x3s1x0 und "
				+ "<https://link.clashofclans.com/en/?action=CopyArmy&army=h0p0e0_1s2x2> danke";
		assertEquals(List.of("u10x0-2x3s1x0", "h0p0e0_1s2x2"), ArmyLink.findeCodes(t));
		assertEquals(List.of("u1x0"), ArmyLink.findeCodes("https://link.clashofclans.com/?action=CopyArmy&army=u1x0"));
		assertTrue(ArmyLink.findeCodes("https://link.clashofclans.com/de?action=OpenPlayerProfile&tag=ABC").isEmpty());
		assertTrue(ArmyLink.findeCodes("https://example.com/?action=CopyArmy&army=u1x0").isEmpty());
		assertTrue(ArmyLink.findeCodes(null).isEmpty());
	}

	@Test
	void hoechstensDreiLinksOhneDoppelte() {
		String l = "https://link.clashofclans.com/de?action=CopyArmy&army=";
		String t = l + "u1x0 " + l + "u1x0 " + l + "u2x0 " + l + "u3x0 " + l + "u4x0";
		assertEquals(List.of("u1x0", "u2x0", "u3x0"), ArmyLink.findeCodes(t));
	}

	@Test
	void liestAlleAbschnitte() {
		ArmyLink.Armee a = ArmyLink.lies("h0p0e0_1-1u10x0-2x3-1x26-1x58-1x51s2x0-1x2i1x62d1x2", N);
		assertNotNull(a);
		assertEquals(List.of(new ArmyLink.Eintrag(10, "Barbarian", "/bild/4000000.png"),
				new ArmyLink.Eintrag(2, "Giant", "/bild/4000003.png")), a.truppen());
		assertEquals(2, a.superTruppen().size());
		assertEquals("Wall Wrecker", a.belagerung().get(0).name());
		assertEquals(2, a.zauber().size());
		assertEquals("Electro Titan", a.cbTruppen().get(0).name());
		assertEquals("Rage Spell", a.cbZauber().get(0).name());
		assertEquals(2, a.helden().size());
		ArmyLink.Held king = a.helden().get(0);
		assertEquals("Barbarian King", king.name());
		assertEquals("L.A.S.S.I", king.pet());
		assertEquals("Rage Vial", king.ausruestung().get(1)[0]);
		assertEquals("Archer Queen", a.helden().get(1).name());
		assertNull(a.helden().get(1).pet());
	}

	@Test
	void unbekannteIdsBleibenSichtbar() {
		ArmyLink.Armee a = ArmyLink.lies("u3x999", N);
		assertEquals("Unbekannt (Truppe 999)", a.truppen().get(0).name());
		ArmyLink.Armee b = ArmyLink.lies("u3x0", id -> {
			throw new RuntimeException("kein Netz");
		});
		assertEquals("Unbekannt (Truppe 0)", b.truppen().get(0).name());
	}

	@Test
	void kaputteCodesWerdenIgnoriert() {
		for (String k : new String[] { "", "u", "u0x0", "ux0", "u1x", "u1x0--2x3", "x1x0", "h", "hx", "u1x0s",
				"h0e1_2_3_4_5" })
			assertNull(ArmyLink.lies(k, N), k);
	}

	@Test
	void embedUndKopierLink() {
		ArmyLink.Armee a = ArmyLink.lies("h0p0e0u10x0s1x0", N);
		MessageEmbed e = ArmyLink.embed(a, "Max", (icon, name) -> "<:x:1>");
		assertEquals("Army-Link", e.getTitle());
		assertEquals(List.of("Truppen", "Zauber", "Helden"), e.getFields().stream().map(MessageEmbed.Field::getName).toList());
		assertEquals("`10x` <:x:1> Barbarian", e.getFields().get(0).getValue());
		assertTrue(e.getFields().get(2).getValue().contains("- <:x:1> L.A.S.S.I"));
		assertEquals("https://link.clashofclans.com/de?action=CopyArmy&army=h0p0e0u10x0s1x0", a.kopierLink());
	}

	@Test
	void langeFelderWerdenGekuerzt() {
		List<String> zeilen = java.util.Collections.nCopies(200, "`1x` Barbarian mit langem Text dahinter");
		String s = ArmyLink.kuerzen(zeilen);
		assertTrue(s.length() <= 1024, "" + s.length());
		assertTrue(s.endsWith("weitere"));
	}

	@Test
	void vollesEmbedBleibtUnterDerDiscordGrenze() {
		List<ArmyLink.Eintrag> viele = java.util.Collections.nCopies(60,
				new ArmyLink.Eintrag(9, "Sehr langer Truppenname zum Fuellen", "x.png"));
		List<ArmyLink.Held> helden = java.util.Collections.nCopies(8, new ArmyLink.Held("Held mit langem Namen", "h.png",
				"Haustier mit langem Namen", "p.png", List.<String[]>of(new String[] { "Ausruestung lang", "e.png" })));
		ArmyLink.Armee a = new ArmyLink.Armee("u1x0", viele, viele, viele, viele, helden, viele, viele);
		MessageEmbed e = ArmyLink.embed(a, "Max", (icon, name) -> "<:emoji_mit_langem_namen:123456789012345678>");
		assertTrue(e.getLength() <= 6000, "" + e.getLength());
		assertEquals("Truppen", e.getFields().get(0).getName());
		assertTrue(e.getDescription() != null && e.getDescription().contains("Nicht alles passt"));
	}
}
