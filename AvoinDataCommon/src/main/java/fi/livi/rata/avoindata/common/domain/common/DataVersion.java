package fi.livi.rata.avoindata.common.domain.common;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Latest version number of a data type. Stored separately from the data so that
 * it survives restarts (as in the case of /trains source version which was
 * previously kept in-memory) and does not go down when data is deleted (for
 * example when reinitializing trains for a date).
 */
@Entity
@Table(name = "data_version")
public class DataVersion {
    public enum Type {
        /** Latest version number given to trains in the Digitraffic /trains API. */
        TRAIN_PUBLIC_API,
        /**
         * Version number for next source system /trains query. Taken from
         * "fira-data-version" in latest response from source.
         * If header is absent, it should be max version of the latest payload.
         */
        TRAIN_SOURCE
    }

    @Id
    public String type;

    public long version;

    public DataVersion() {
    }
}
