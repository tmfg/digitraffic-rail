package fi.livi.rata.avoindata.updater.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.google.common.collect.Lists;

import fi.livi.rata.avoindata.common.dao.DataVersionRepository;
import fi.livi.rata.avoindata.common.dao.train.TrainRepository;
import fi.livi.rata.avoindata.common.domain.common.DataVersion;
import fi.livi.rata.avoindata.common.domain.common.TrainApiConstants;
import fi.livi.rata.avoindata.common.domain.train.Train;

/**
 * Keeps the train version numbers in the data_version table, so that they
 * survive restarts and do not go down if trains are deleted from the database.
 */
@Service
public class TrainVersionService {
    private static final Logger log = LoggerFactory.getLogger(TrainVersionService.class);

    private final DataVersionRepository dataVersionRepository;
    private final TrainRepository trainRepository;

    public TrainVersionService(final DataVersionRepository dataVersionRepository,
            final TrainRepository trainRepository) {
        this.dataVersionRepository = dataVersionRepository;
        this.trainRepository = trainRepository;
    }

    /**
     * Sets a new /trains API version on the given trains. Usually they all get the same version. Only in the rare
     * case that there are more trains than fit in one /trains response ({@link TrainApiConstants#MAX_TRAINS_PER_VERSION})
     * they are split into groups, and each group gets its own, increasing version.
     * The stored version stays locked until the caller's transaction ends, so trains saved at the same time
     * cannot get the same version and API users see the versions in increasing order.
     */
    @Transactional
    public void assignApiVersions(final List<Train> trains) {
        if (trains.isEmpty()) {
            return;
        }

        final List<List<Train>> groups = Lists.partition(trains, TrainApiConstants.MAX_TRAINS_PER_VERSION);
        long version = increaseApiVersion(groups.size());
        for (final List<Train> group : groups) {
            for (final Train train : group) {
                train.version = version;
            }
            version++;
        }
    }

    /**
     * Increases the stored /trains API version by one and returns it. Locked like {@link #assignApiVersions}.
     */
    @Transactional
    public long nextApiVersion() {
        return increaseApiVersion(1);
    }

    /**
     * Increases the stored version by numberOfVersions and returns the first new version.
     */
    private long increaseApiVersion(final int numberOfVersions) {
        final DataVersion apiVersion = getForUpdate(DataVersion.Type.TRAIN_PUBLIC_API);
        // Never go below versions already given to trains, for example if the stored version was set too low by hand
        // or an older updater saved trains after the migration had filled this table.
        final long maxTrainVersion = trainRepository.getMaxApiVersion();
        if (maxTrainVersion > apiVersion.version) {
            log.error("method=increaseApiVersion data_version is lower than max(train.version), continuing from max(train.version) dataVersion={} maxTrainVersion={}",
                    apiVersion.version, maxTrainVersion);
        }
        final long current = Math.max(apiVersion.version, maxTrainVersion);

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
