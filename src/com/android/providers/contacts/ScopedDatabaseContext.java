package com.android.providers.contacts;

import android.os.LocaleList;
import android.os.Parcel;
import android.os.Parcelable;

import java.util.Locale;

/**
 * Data of {@link ClientContactsProvider2}: the rows of a {@link ScopedContactsDatabase} and the
 * state of ContactsProvider that queries against them depend on, see
 * {@link ScopedContactsProvider#METHOD_GET_SCOPED_DATABASE}.
 */
class ScopedDatabaseContext implements Parcelable {
    ScopedContactsDatabase.Rows rows;
    /**
     * See {@link ContactsDatabaseHelper#getCurrentCountryIso}.
     */
    String countryIso;
    /**
     * Default locales of ContactsProvider, which locale-dependent data of the contacts database is
     * built for, see {@link ClientContactsProvider2#create}.
     */
    LocaleList locales;
    /**
     * Default locale of ContactsProvider, which is the primary locale that locale-dependent data
     * of the contacts database is built for, see {@link LocaleSet#getPrimaryLocale}. It isn't the
     * first one of {@link #locales} if the system chose another one of them.
     */
    Locale primaryLocale;
    /**
     * See {@link ContactsProvider2#isDataProjectionRestricted}, which depends on the target SDK of
     * the app.
     */
    boolean restrictDataColumns;
    /** A grant to an empty group still counts as a configured scope. */
    boolean hasNoScopes;

    ScopedDatabaseContext() {
    }

    ScopedDatabaseContext(Parcel p) {
        countryIso = p.readString8();
        locales = LocaleList.CREATOR.createFromParcel(p);
        primaryLocale = Locale.forLanguageTag(p.readString8());
        restrictDataColumns = p.readBoolean();
        hasNoScopes = p.readBoolean();
        // read last: nothing fails between unparcelling the rows and returning them to the
        // caller, which closes them
        rows = ScopedContactsDatabase.Rows.CREATOR.createFromParcel(p);
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString8(countryIso);
        locales.writeToParcel(dest, 0);
        dest.writeString8(primaryLocale.toLanguageTag());
        dest.writeBoolean(restrictDataColumns);
        dest.writeBoolean(hasNoScopes);
        rows.writeToParcel(dest, 0);
    }

    @Override
    public int describeContents() {
        return CONTENTS_FILE_DESCRIPTOR;
    }

    public static final Creator<ScopedDatabaseContext> CREATOR = new Creator<>() {
        @Override
        public ScopedDatabaseContext createFromParcel(Parcel source) {
            return new ScopedDatabaseContext(source);
        }

        @Override
        public ScopedDatabaseContext[] newArray(int size) {
            return new ScopedDatabaseContext[size];
        }
    };
}
