package fi.livi.rata.avoindata.updater.service;

import java.util.List;
import java.util.stream.LongStream;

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
     * Increases the stored /trains API version by numberOfVersions and returns the new versions.
     * For example, if the stored version is 100 and numberOfVersions is 2, this stores 102 and returns [101, 102].
     * Usually only one version is needed. Several are needed only in the rare case that one update has
     * more trains than fit in one /trains response ({@link fi.livi.rata.avoindata.common.domain.common.TrainApiConstants#MAX_TRAINS_PER_VERSION}).
     * The stored version stays locked until the caller's transaction ends, so trains saved at the same time
     * cannot get the same version and API users see the versions in increasing order.
     */
    @Transactional
    public List<Long> nextApiVersions(final int numberOfVersions) {
        final DataVersion apiVersion = getForUpdate(DataVersion.Type.TRAIN_PUBLIC_API);
        // Never go below versions already given to trains, for example if the stored version was set too low by hand
        // or an older updater saved trains after the migration had filled this table.
        final long current = Math.max(apiVersion.version, trainRepository.getMaxApiVersion());

        apiVersion.version = current + numberOfVersions;
        dataVersionRepository.save(apiVersion);

        return LongStream.rangeClosed(current + 1, current + numberOfVersions).boxed().toList();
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
