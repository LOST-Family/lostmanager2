package lostmanager.commands.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageEditAction;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;
import net.dv8tion.jda.api.utils.AttachedFile;

/**
 * /api (11.12.2026, zweite Testrunde): nur ab Vize; Abgelehnte bekommen eine nur für sie
 * sichtbare Antwort und lösen keinen API-Aufruf aus. Die CoC-API ist die Attrappe der RollenBasis.
 */
class ApiCommandRechteTest extends RollenBasis {

	static final String VIZE = "9100000000000000081";
	static final String MITGLIED = "9100000000000000082";

	@BeforeEach
	void aufbauApi() {
		user(VIZE, false);
		user(MITGLIED, false);
		spieler("#RTAPIV", VIZE, CLAN1, "coLeader");
		spieler("#RTAPIM", MITGLIED, CLAN1, "member");
	}

	/** Fängt replyEmbeds(...).setEphemeral(..) ein: [Beschreibung, ephemeral]. */
	static List<Object> direktAntwort(Lauf l) {
		List<Object> erg = new CopyOnWriteArrayList<>();
		ReplyCallbackAction reply = mock(ReplyCallbackAction.class, inv -> {
			if (inv.getMethod().getName().equals("setEphemeral"))
				erg.add(inv.getArgument(0));
			return Answers.RETURNS_SELF.answer(inv);
		});
		when(l.event.replyEmbeds(any(MessageEmbed.class))).thenAnswer(i -> {
			erg.add(0, i.getArgument(0, MessageEmbed.class).getDescription());
			return reply;
		});
		return erg;
	}

	@Test
	void mitgliedWirdAbgelehntOhneApiAufruf() {
		Lauf l = befehl("api", MITGLIED, "tag", "#RTX");
		when(l.event.getSubcommandGroup()).thenReturn("players");
		when(l.event.getSubcommandName()).thenReturn("get");
		List<Object> a = direktAntwort(l);
		new ApiCommand().onSlashCommandInteraction(l.event);
		assertTrue(((String) a.get(0)).contains("Vize-Anführer"), a.toString());
		assertEquals(Boolean.TRUE, a.get(1), "Ablehnung nur für den Ausführenden");
		verify(l.event, never()).deferReply();
	}

	@Test
	void unbekannterEndpunktWirdAbgelehnt() {
		Lauf l = befehl("api", VIZE);
		when(l.event.getSubcommandGroup()).thenReturn("players");
		when(l.event.getSubcommandName()).thenReturn("gibtsnicht");
		List<Object> a = direktAntwort(l);
		new ApiCommand().onSlashCommandInteraction(l.event);
		assertTrue(((String) a.get(0)).contains("Unbekannter Endpunkt"), a.toString());
		verify(l.event, never()).deferReply();
	}

	@SuppressWarnings("unchecked")
	@Test
	void vizeBekommtDieApiAntwortAlsDatei() throws Exception {
		API.put("/players/#RTAPI1", "{\"tag\":\"#RTAPI1\",\"name\":\"Probe\"}");
		Lauf l = befehl("api", VIZE, "tag", "#RTAPI1");
		when(l.event.getSubcommandGroup()).thenReturn("players");
		when(l.event.getSubcommandName()).thenReturn("get");
		WebhookMessageEditAction<net.dv8tion.jda.api.entities.Message> edit = mock(WebhookMessageEditAction.class,
				inv -> {
					if (inv.getMethod().getName().equals("setEmbeds") && inv.getArgument(0) instanceof MessageEmbed e)
						l.antworten.add(e.getDescription());
					if (inv.getMethod().getName().equals("queue")) {
						l.erste.countDown();
						return null;
					}
					return Answers.RETURNS_SELF.answer(inv);
				});
		when(l.event.getHook().editOriginalAttachments(any(AttachedFile[].class))).thenReturn(edit);
		new ApiCommand().onSlashCommandInteraction(l.event);
		assertTrue(l.antwort().contains("HTTP 200"), l.antworten.toString());
		verify(l.event).deferReply();
	}
}
