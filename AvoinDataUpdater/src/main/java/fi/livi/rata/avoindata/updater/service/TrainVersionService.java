package fi.livi.rata.avoindata.updater.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import fi.livi.rata.avoindata.common.dao.DataVersionRepository;
import fi.livi.rata.avoindata.common.dao.train.TrainRepository;
import fi.livi.rata.avoindata.common.domain.common.DataVersion;

/**
 * Keeps the train version numbers in the data_version table, so that they
 * survive restarts and do not go down if trains are deleted from the database.
 */
@Service
public class TrainVersionService {
    private final DataVersionRepository dataVersionRepository;
    private final TrainRepository trainRepository;

    public TrainVersionService(final DataVersionRepository dataVersionRepository,
            final TrainRepository trainRepository) {
        this.dataVersionRepository = dataVersionRepository;
        this.trainRepository = trainRepository;
    }

    /**
     * Takes the next numberOfVersions version numbers for the /trains API and returns the first of them.
     * Usually only one version is needed. Several are needed only in the rare case that one update has
     * more trains than fit in one /trains response ({@link fi.livi.rata.avoindata.common.domain.common.TrainApiConstants#MAX_TRAINS_PER_VERSION}).
     * The stored version stays locked until the caller's transaction ends, so trains saved at the same time
     * cannot get the same version and API users see the versions in increasing order.
     */
    @Transactional
    public long reserveApiVersions(final int numberOfVersions) {
        final DataVersion apiVersion = getForUpdate(DataVersion.Type.TRAIN_PUBLIC_API);
        // A train can have a higher version than the stored one if someone has changed
        // versions by hand.
        final long current = Math.max(apiVersion.version, trainRepository.getMaxApiVersion());

        apiVersion.version = current + numberOfVersions;
        dataVersionRepository.save(apiVersion);

        return current + 1;
    }

    @Transactional(readOnly = true)
    public long getApiVersion() {
        return get(DataVersion.Type.TRAIN_PUBLIC_API);
    }

    @Transactional(readOnly = true)
    public long getSourceVersion() {
        return get(DataVersion.Type.TRAIN_SOURCE);
    }

    @Transactional
    public void setSourceVersion(final long sourceVersion) {
        final DataVersion version = getForUpdate(DataVersion.Type.TRAIN_SOURCE);
        version.version = sourceVersion;
        dataVersionRepository.save(version);
    }

    private long get(final DataVersion.Type type) {
        return dataVersionRepository.findById(type.name())
                .map(v -> v.version)
                .orElseThrow(() -> missing(type));
    }

    private DataVersion getForUpdate(final DataVersion.Type type) {
        return dataVersionRepository.findByTypeForUpdate(type.name()).orElseThrow(() -> missing(type));
    }

    private static IllegalStateException missing(final DataVersion.Type type) {
        return new IllegalStateException("data_version row " + type + " is missing, it is added by a Flyway migration");
    }
}
