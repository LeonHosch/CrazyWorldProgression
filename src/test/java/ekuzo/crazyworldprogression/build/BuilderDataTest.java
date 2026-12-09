package ekuzo.crazyworldprogression.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BuilderDataTest {
    private static final UUID ANNA = UUID.randomUUID(), BEN = UUID.randomUUID(), CARL = UUID.randomUUID();

    @Test
    void ownersAndTrustedBuildersMayEdit() {
        BuilderData data = new BuilderData();
        data.addBuilder(ANNA, "Anna");
        data.addBuilder(BEN, "Ben");
        data.setOwner(BuildAccess.POCKET, "cwp:castle", ANNA);
        assertTrue(BuildAccess.canEdit(data, ANNA, BuildAccess.POCKET, "cwp:castle"));
        assertFalse(BuildAccess.canEdit(data, BEN, BuildAccess.POCKET, "cwp:castle"));
        assertTrue(data.trust(ANNA, BEN));
        assertFalse(data.trust(ANNA, BEN));
        assertTrue(BuildAccess.canEdit(data, BEN, BuildAccess.POCKET, "cwp:castle"));
        // Trust goes one way only.
        data.setOwner(BuildAccess.SCRIPT, "ben_boss", BEN);
        assertFalse(BuildAccess.canEdit(data, ANNA, BuildAccess.SCRIPT, "ben_boss"));
        assertFalse(BuildAccess.canEdit(data, CARL, BuildAccess.POCKET, "cwp:castle"));
        assertTrue(data.untrust(ANNA, BEN));
        assertFalse(BuildAccess.canEdit(data, BEN, BuildAccess.POCKET, "cwp:castle"));
    }

    @Test
    void unownedThingsAreForAdminsOnly() {
        BuilderData data = new BuilderData();
        assertFalse(BuildAccess.canEdit(data, ANNA, BuildAccess.PORTAL, "cwp:old"));
        data.setOwner(BuildAccess.PORTAL, "cwp:old", ANNA);
        assertEquals(List.of("portal|cwp:old"), data.owned(ANNA));
        data.setOwner(BuildAccess.PORTAL, "cwp:old", null);
        assertEquals(List.of(), data.owned(ANNA));
    }

    @Test
    void worldBuildersEditUnownedThingsButNotOthersOwn() {
        BuilderData data = new BuilderData();
        assertTrue(data.setWorldBuilder(BEN, "Ben", true));
        assertTrue(data.isBuilder(BEN));
        assertTrue(BuildAccess.canEdit(data, BEN, BuildAccess.PORTAL, "cwp:spawn_gate"));
        data.setOwner(BuildAccess.POCKET, "cwp:anna_keep", ANNA);
        assertFalse(BuildAccess.canEdit(data, BEN, BuildAccess.POCKET, "cwp:anna_keep"));
        assertTrue(data.setWorldBuilder(BEN, "Ben", false));
        assertTrue(data.isBuilder(BEN));
        assertFalse(BuildAccess.canEdit(data, BEN, BuildAccess.PORTAL, "cwp:spawn_gate"));
        data.setWorldBuilder(BEN, "Ben", true);
        data.removeBuilder(BEN);
        assertFalse(data.isWorldBuilder(BEN));
    }

    @Test
    void roleListKeepsNames() {
        BuilderData data = new BuilderData();
        assertTrue(data.addBuilder(ANNA, "Anna"));
        assertFalse(data.addBuilder(ANNA, "Anna"));
        data.rememberName(ANNA, "Annabel");
        assertEquals("Annabel", data.name(ANNA));
        assertTrue(data.removeBuilder(ANNA));
        assertFalse(data.isBuilder(ANNA));
    }
}
