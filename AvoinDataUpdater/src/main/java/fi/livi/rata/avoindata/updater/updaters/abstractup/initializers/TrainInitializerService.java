package fi.livi.rata.avoindata.updater.updaters.abstractup.initializers;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import fi.livi.rata.avoindata.common.utils.TimingUtil;
import fi.livi.rata.avoindata.updater.service.RipaService;
import fi.livi.rata.avoindata.updater.service.stopmonitoring.UnknownDelayOrTrackUpdaterService;
import fi.livi.rata.avoindata.updater.service.stopsector.StopSectorUpdater;
import org.apache.commons.lang3.time.StopWatch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import fi.livi.rata.avoindata.common.domain.train.Train;
import fi.livi.rata.avoindata.updater.service.TrainLockExecutor;
import fi.livi.rata.avoindata.updater.service.TrainPublishingService;
import fi.livi.rata.avoindata.updater.service.TrainVersionService;
import fi.livi.rata.avoindata.updater.service.routeset.TimeTableRowByRoutesetUpdateService;
import fi.livi.rata.avoindata.updater.service.isuptodate.LastUpdateService;
import fi.livi.rata.avoindata.updater.updaters.abstractup.AbstractPersistService;
import fi.livi.rata.avoindata.updater.updaters.abstractup.persist.TrainPersistService;

@Service
public class TrainInitializerService extends AbstractDatabaseInitializer<Train> {
    private final TrainPersistService trainPersistService;
    private final TrainLockExecutor trainLockExecutor;
    private final TrainPublishingService trainPublishingService;
    private final TimeTableRowByRoutesetUpdateService timeTableRowByRoutesetUpdateService;
    private final StopSectorUpdater stopSectorUpdater;
    private final UnknownDelayOrTrackUpdaterService unknownDelayOrTrackUpdaterService;
    private final LastUpdateService lastUpdateService;
    private final TrainVersionService trainVersionService;

    private static final Logger log = LoggerFactory.getLogger(TrainInitializerService.class);

    public TrainInitializerService(final TrainPersistService trainPersistService,
                                   final TrainLockExecutor trainLockExecutor,
                                   final TrainPublishingService trainPublishingService,
                                   final TimeTableRowByRoutesetUpdateService timeTableRowByRoutesetUpdateService,
                                   final StopSectorUpdater stopSectorUpdater,
                                   final UnknownDelayOrTrackUpdaterService unknownDelayOrTrackUpdaterService,
                                   final LastUpdateService lastUpdateService,
                                   final TrainVersionService trainVersionService) {
        this.trainPersistService = trainPersistService;
        this.trainLockExecutor = trainLockExecutor;
        this.trainPublishingService = trainPublishingService;
        this.timeTableRowByRoutesetUpdateService = timeTableRowByRoutesetUpdateService;
        this.stopSectorUpdater = stopSectorUpdater;
        this.unknownDelayOrTrackUpdaterService = unknownDelayOrTrackUpdaterService;
        this.lastUpdateService = lastUpdateService;
        this.trainVersionService = trainVersionService;
    }

    @Override
    public String getPrefix() {
        return "trains";
    }

    @Override
    public AbstractPersistService<Train> getPersistService() {
        return trainPersistService;
    }

    @Override
    protected Class<Train[]> getEntityCollectionClass() {
        return Train[].class;
    }

    /**
     * Used when the trains of a whole day are fetched, at startup and on /reinitialize.
     * Sets each train's sourceVersion before saving overwrites train.version with the API version, so that
     * the old trains update can later ask the source system for changes to these trains.
     */
    @Override
    protected List<Train> getForADay(final String path, final LocalDate date, final Class<Train[]> type) {
        final List<Train> trains = super.getForADay(path, date, type);
        trains.forEach(t -> t.sourceVersion = t.version);
        return trains;
    }

    @Override
    protected List<Train> doUpdate() {
        final StopWatch time = StopWatch.createStarted();

        try {
            // Read from the database on every update so that a value fixed by hand is used without a restart
            final long querySourceVersion = trainVersionService.getSourceVersion();
            final var response = fetchData(querySourceVersion);
            final List<Train> trains = Arrays.asList(response.body());
            final long middle = time.getDuration().toMillis();

            final var updatedTrains = trainLockExecutor.executeInLock(this.getPrefix(), () -> {
                final long apiVersionBefore = trainVersionService.getApiVersion();

                modifyEntitiesBeforePersist(trains);

                final long newSourceVersion = setSourceVersionsAndGetNext(trains, querySourceVersion, response.version());
                final var updatedEntities = trainPersistService.updateEntitiesAndSourceVersion(trains, newSourceVersion);

                lastUpdateService.update(getPrefix());

                logUpdate(querySourceVersion, time.getDuration().toMillis(), updatedEntities.size(),
                        newSourceVersion, apiVersionBefore, getPrefix(), middle);

                return updatedEntities;
            });

           trainPublishingService.publish(updatedTrains);

           return updatedTrains;
        } catch (final Throwable t) {
            log.error("method=doUpdate failed {} tookMs={}", t.getMessage(), time.getDuration().toMillis(), t);
            throw new RuntimeException(t);
        }
    }

    private RipaService.ResponseWithVersion<Train[]> fetchData(final long querySourceVersion) {
        log.debug("method=fetchData Starting data update");

        final String targetPath = String.format("%s?version=%d", getPrefix(), querySourceVersion);

        log.info("method=fetchData Fetching prefix={} from api={}", getPrefix(), targetPath);

        return ripaService.getFromRipaRestTemplateWithVersion(targetPath, Train[].class);
    }

    /**
     * Sets each train's sourceVersion and returns the source version to use in the next query.
     *
     * Each train's sourceVersion is set from train.version, which the deserializer
     * populates with the max version number embedded in the payload (from TimeTableRow.version
     * fields). This must be done before updateEntities() overwrites train.version with the API version.
     *
     * The next source version is the fira-data-version response header. If the header is absent,
     * the max sourceVersion across the batch is used so the next query does not fetch the same trains again.
     */
    private long setSourceVersionsAndGetNext(final List<Train> trains, final long previousSourceVersion, final Long responseSourceVersion) {
        trains.forEach(t -> t.sourceVersion = t.version);

        final long newSourceVersion;
        if (responseSourceVersion != null) {
            newSourceVersion = responseSourceVersion;
            log.info("method=setSourceVersionsAndGetNext advancing source version from {} to {} (from fira-data-version header)",
                    previousSourceVersion, newSourceVersion);
        } else {
            newSourceVersion = trains.stream()
                    .mapToLong(t -> t.sourceVersion)
                    .max()
                    .orElse(previousSourceVersion);
            log.error("method=setSourceVersionsAndGetNext fira-data-version header not present in response, advancing source version from {} to {} using payload max",
                    previousSourceVersion, newSourceVersion);
        }

        return newSourceVersion;
    }

    private void logUpdate(final long previousSourceVersion, final long tookMs, final long count, final long newSourceVersion, final long apiVersionBefore, final String prefix,
                           final long middleMs) {
        log.info("method=logUpdate Updated data for count={} prefix={} in tookMs={} ms total ( json retrieve {} ms, previousSourceVersion={} newSourceVersion={} sourceVersionDiff={} apiVersionBefore={} )",
            count, prefix, tookMs, middleMs, previousSourceVersion, newSourceVersion, (newSourceVersion - previousSourceVersion), apiVersionBefore);
    }

    @Override
    public List<Train> modifyEntitiesBeforePersist(final List<Train> trains) {
        if (!trains.isEmpty()) {
            mergeUdots(trains);
            mergeStopSectors(trains);
            mergeRoutesets(trains);
        }

        return trains;
    }

    private void mergeUdots(final List<Train> trains) {
        TimingUtil.log(log, "mergeUdots", () -> unknownDelayOrTrackUpdaterService.mergeUdots(trains));
    }

    private void mergeStopSectors(final List<Train> trains) {
        TimingUtil.log(log, "mergeStopSectors", () -> stopSectorUpdater.mergeStopSectors(trains));
    }

    private void mergeRoutesets(final List<Train> trains) {
        TimingUtil.log(log, "mergeRoutesets", () -> timeTableRowByRoutesetUpdateService.updateByTrains(trains));
    }
}
