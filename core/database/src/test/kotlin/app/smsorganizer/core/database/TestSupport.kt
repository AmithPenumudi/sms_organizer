package app.smsorganizer.core.database

/** One label, dated, through the production [MessageLabelDao.saveAll]. */
internal suspend fun MessageLabelDao.upsert(
    entity: MessageLabelEntity,
    messageDate: Long = 0,
) = saveAll(listOf(DatedLabelEntity(entity, messageDate)))
