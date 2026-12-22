package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.source.ExternalAccessory;

public class TagKindTest {
    @Test
    public void eachSourceHasItsOwnName() {
        assertEquals(R.string.kind_find_hub, TagKind.of(ExternalAccessory.newGoogle("g", "Bag"), false, false));
        assertEquals(R.string.kind_openhaystack,
                TagKind.of(ExternalAccessory.newOpenHaystack("o", "Bag", List.of("00")), false, false));
        assertEquals(R.string.kind_airtag, TagKind.of(null, true, false));
        assertEquals(R.string.kind_apple, TagKind.of(null, false, true));
        assertEquals("a Chipolo and the like", R.string.kind_find_my, TagKind.of(null, false, false));
    }
}
