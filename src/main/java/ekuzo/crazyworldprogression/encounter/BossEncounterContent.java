package ekuzo.crazyworldprogression.encounter;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentSection;

import java.util.List;

/** Boss encounters as a content pack section: definitions with their area, bosses and the loot pools they roll. */
public final class BossEncounterContent {
    private BossEncounterContent() { }

    public static ContentSection encounters() {
        return new CodecSection<>("boss_encounter", "boss encounters",
                () -> CwpModule.BOSS_ENCOUNTERS.enabled(), BossEncounterData.Encounter.CODEC,
                BossEncounters::list, encounter -> encounter.id().toString(),
                CodecSection.Writer.each(BossEncounters::save, encounter -> encounter.id().toString()),
                List.of(new CodecSection.Link("loot_pools", "loot_pool")));
    }
}
