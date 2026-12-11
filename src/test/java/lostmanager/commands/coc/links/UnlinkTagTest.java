package lostmanager.commands.coc.links;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;

/** /unlink normalisiert den Tag wie /link (11.12.2026). */
class UnlinkTagTest extends RollenBasis {

	static final String VIZE = "9100000000000000061";
	static final String FREMD = "9100000000000000062";

	@Test
	void unlinkOhneRauteFindetDenAccountWieLink() throws Exception {
		user(VIZE, false);
		spieler("#RTUVIZE", VIZE, CLAN1, "coLeader");
		spieler("#RTU1", FREMD, null, null);
		Lauf l = befehl("unlink", VIZE, "tag", " rtu1");
		new unlink().onSlashCommandInteraction(l.event);
		assertTrue(LinkRechteTest.warte(l).contains("erfolgreich gelöscht"), l.antworten.toString());
		assertNull(DBUtil.getValueFromSQL("SELECT 1 FROM players WHERE coc_tag = '#RTU1'", Integer.class));
	}
}
