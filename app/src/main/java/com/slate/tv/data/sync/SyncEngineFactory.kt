package com.slate.tv.data.sync

import com.slate.tv.data.cloud.CloudTransport
import com.slate.tv.data.db.SlateDatabase

/** The engine over this app's Room database. */
fun SyncEngine(
    database: SlateDatabase,
    transport: CloudTransport,
    actions: SyncActions,
    clock: () -> Long = System::currentTimeMillis,
) = SyncEngine(database.syncDao(), SyncStore(database, actions), transport, actions, clock)
