package dev.wander.android.opentagviewer.ui.maps;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.data.model.BeaconInformation;
import dev.wander.android.opentagviewer.source.ExternalAccessory;

/** The small label beside a tag's name saying what it is: AirTag, SmartTag and so on. */
public final class TagKind {
    private TagKind() {
    }

    @StringRes
    public static int of(final BeaconInformation beacon) {
        return of(beacon.getOwnedBeaconAccessoryJson(), beacon.isAirTag(), beacon.isOwnDevice());
    }

    @StringRes
    static int of(@Nullable final String accessoryJson, final boolean airTag, final boolean ownDevice) {
        if (ExternalAccessory.isSamsungTag(accessoryJson)) {
            return R.string.kind_smarttag;
        }
        if (ExternalAccessory.isSamsungDevice(accessoryJson)) {
            return R.string.kind_galaxy;
        }
        if (ExternalAccessory.isGoogle(accessoryJson)) {
            return R.string.kind_find_hub;
        }
        if (ExternalAccessory.isOpenHaystack(accessoryJson)) {
            return R.string.kind_openhaystack;
        }
        if (airTag) {
            return R.string.kind_airtag;
        }
        return ownDevice ? R.string.kind_apple : R.string.kind_find_my;
    }
}
