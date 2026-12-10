package lostmanager.commands.coc.memberlist;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.utils.concurrent.Task;

/** /cwlmemberstatus: wer mit der Team-Rolle sitzt (laut API) nicht im CWL-Clan, und der Ping-Knopf. */
class CwlmemberstatusTest extends RollenBasis {

	static final String VIZE = "9100000000000000011";

	@SuppressWarnings("unchecked")
	void mitgliederLaden(List<Member> liste) {
		Task<List<Member>> task = mock(Task.class);
		try {
			when(task.get()).thenReturn(liste);
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
		when(guild.loadMembers()).thenReturn(task);
	}

	Member person(String id, Role r) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(id);
		when(m.getAsMention()).thenReturn("<@" + id + ">");
		when(m.getRoles()).thenReturn(new ArrayList<>(List.of(r)));
		return m;
	}

	@Test
	void imClanUndNichtImClanUndPingKnopf() throws Exception {
		user(VIZE, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		Role team = rollen.get(ROLLE_MEMBER_2);
		when(team.getName()).thenReturn("Team 1");
		user("9100000000000000031", false);
		spieler("#RTDRIN", "9100000000000000031", null, null);
		user("9100000000000000032", false);
		spieler("#RTDRAUSSEN", "9100000000000000032", null, null);
		API.put("/players/#RTDRIN", "{\"name\":\"Drin\",\"clan\":{\"tag\":\"#RTCLAN1\"}}");
		API.put("/players/#RTDRAUSSEN", "{\"name\":\"Draussen\",\"clan\":{\"tag\":\"#ANDERER\"}}");
		List<Member> alle = List.of(person("9100000000000000031", team), person("9100000000000000032", team));
		mitgliederLaden(alle);
		Lauf l = befehl("cwlmemberstatus", VIZE, "cwl_clan_tag", "#rtclan1");
		rolleOption(l, "team_role", team);
		new cwlmemberstatus().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertTrue(a.contains("Im Clan (1)") && a.contains("<@9100000000000000031> (Name #RTDRIN"), a);
		assertTrue(a.contains("Nicht im Clan (1)") && a.contains("<@9100000000000000032>"), a);
		assertNotNull(l.inhalt);
		assertFalse(l.inhalt.isBlank(), "kodierte IDs für den Ping-Knopf");
	}

	@Test
	void verlangtVizeUndBeideParameter() throws Exception {
		user(VIZE, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		user("9100000000000000031", false);
		Lauf nein = befehl("cwlmemberstatus", "9100000000000000031", "cwl_clan_tag", CLAN1);
		rolleOption(nein, "team_role", rollen.get(ROLLE_MEMBER_2));
		new cwlmemberstatus().onSlashCommandInteraction(nein.event);
		assertTrue(nein.antwort().contains("mindestens Vize-Anführer"));
		Lauf fehlt = befehl("cwlmemberstatus", VIZE, "cwl_clan_tag", CLAN1);
		new cwlmemberstatus().onSlashCommandInteraction(fehlt.event);
		assertTrue(fehlt.antwort().contains("erforderlich"));
	}

	@Test
	void vieleNichtImClanPassenInEineNachrichtUndDieEmbedGrenze() throws Exception {
		user(VIZE, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		Role team = rollen.get(ROLLE_MEMBER_2);
		when(team.getName()).thenReturn("Team 1");
		List<Member> alle = new ArrayList<>();
		for (int i = 0; i < 200; i++) {
			alle.add(person(String.valueOf(9100000000000020000L + i), team));
		}
		mitgliederLaden(alle);
		Lauf l = befehl("cwlmemberstatus", VIZE, "cwl_clan_tag", CLAN1);
		rolleOption(l, "team_role", team);
		new cwlmemberstatus().onSlashCommandInteraction(l.event);
		String a = l.antwort();
		assertFalse(a.startsWith("Unerwarteter Fehler"), "Befehl darf an 200 Pings nicht scheitern: " + a);
		assertTrue(l.inhalt == null || l.inhalt.length() <= 2000, "Nachrichtentext höchstens 2000 Zeichen");
	}

	@Test
	void pingKnopfSchicktAlleErwaehnungenInStuecken() throws Exception {
		user(VIZE, false);
		spieler("#RTVIZE", VIZE, CLAN1, "coLeader");
		List<String> ids = new ArrayList<>();
		java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(150 * 8);
		for (int i = 0; i < 150; i++) {
			long id = 9100000000000020000L + i;
			ids.add(String.valueOf(id));
			b.putLong(id);
		}
		String inhalt = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b.array());
		ButtonInteractionEvent ev = mock(ButtonInteractionEvent.class);
		when(ev.getComponentId()).thenReturn("cwlmsping");
		net.dv8tion.jda.api.entities.User u = mock(net.dv8tion.jda.api.entities.User.class);
		when(u.getId()).thenReturn(VIZE);
		when(ev.getUser()).thenReturn(u);
		Message msg = mock(Message.class);
		when(msg.getContentRaw()).thenReturn(inhalt);
		when(ev.getMessage()).thenReturn(msg);
		when(ev.deferEdit()).thenReturn(mock(net.dv8tion.jda.api.requests.restaction.interactions.MessageEditCallbackAction.class));
		net.dv8tion.jda.api.interactions.InteractionHook hook = mock(net.dv8tion.jda.api.interactions.InteractionHook.class,
				Answers.RETURNS_MOCKS);
		when(ev.getHook()).thenReturn(hook);
		net.dv8tion.jda.api.interactions.components.buttons.ButtonInteraction inter = mock(net.dv8tion.jda.api.interactions.components.buttons.ButtonInteraction.class);
		MessageChannelUnion kanal = mock(MessageChannelUnion.class);
		when(inter.getMessageChannel()).thenReturn(kanal);
		when(ev.getInteraction()).thenReturn(inter);
		List<String> gesendet = new CopyOnWriteArrayList<>();
		when(kanal.sendMessage(any(CharSequence.class))).thenAnswer(i -> {
			String t = i.getArgument(0).toString();
			if (t.length() > 2000) {
				throw new IllegalArgumentException("Content may not exceed 2000 characters");
			}
			gesendet.add(t);
			return mock(MessageCreateAction.class);
		});
		new cwlmemberstatus().onButtonInteraction(ev);
		Thread.sleep(1500);
		String alle = String.join(" ", gesendet);
		for (String id : ids) {
			assertTrue(alle.contains("<@" + id + ">"), "Ping fehlt für " + id + " (gesendet: " + gesendet.size() + " Nachrichten)");
		}
	}
}
