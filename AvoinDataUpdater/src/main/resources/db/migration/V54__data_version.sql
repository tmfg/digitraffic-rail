-- Latest version number of each data type. Kept here so that it never goes down when data is deleted,
-- for example when the trains of one day are fetched again.
CREATE TABLE `data_version` (
    `type` VARCHAR(50) NOT NULL,
    `version` BIGINT NOT NULL,
    PRIMARY KEY (`type`)
);

insert into data_version (type, version)
select 'TRAIN_PUBLIC_API', coalesce(max(version), 0) from train;

-- Trains saved before source_version existed have it null or 0, so fall back to the API version as the updater did on startup.
insert into data_version (type, version)
select 'TRAIN_SOURCE', case when coalesce(max(source_version), 0) > 0 then max(source_version) else coalesce(max(version), 0) end
from train;
