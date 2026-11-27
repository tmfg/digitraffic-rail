package fi.livi.rata.avoindata.common.dao;

import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import fi.livi.rata.avoindata.common.domain.common.DataVersion;
import jakarta.persistence.LockModeType;

@Repository
public interface DataVersionRepository extends CustomGeneralRepository<DataVersion, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from DataVersion v where v.type = ?1")
    Optional<DataVersion> findByTypeForUpdate(final String type);
}
