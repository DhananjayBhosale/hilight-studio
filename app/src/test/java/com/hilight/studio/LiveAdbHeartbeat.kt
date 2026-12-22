package com.hilight.studio

import android.content.Context
import com.hilight.core.RendererContract
import org.json.JSONObject
import java.io.File

/**
 * A live, current adb helper, as its heartbeat file says, so a real [Store]'s `send()` drives it and
 * writes its document to the bridge. Write it again before each push: a heartbeat older than 4 s is
 * not alive.
 */
internal object LiveAdbHeartbeat {
    const val INSTANCE = "adb-instance-1"

    fun write(context: Context) {
        File(Bridge.stateFile(context).parentFile, "helper_status.json").writeText(
            JSONObject()
                .put("ts", System.currentTimeMillis()).put("pid", 4321).put("uid", 2000).put("owner", "adb")
                .put("rendererInstanceId", INSTANCE).put("ledCount", 8).put("session", true)
                .put("blackClearPending", false).put("blackClearTerminal", true)
                .put("blackClearUnreleasedFatal", false).put("blackClearResult", "succeeded")
                .put("blackClearAttemptResult", "succeeded").put("blackClearStage", "closed")
                .put("blackClearTimestampElapsedMs", 0L).put("blackClearCycleId", 1L)
                .put("blackClearCycleSource", "automatic").put("blackClearAttemptsUsed", 1)
                .put("blackClearAttemptsRemaining", 0).put("blackClearStopAttemptAvailable", false)
                .put("blackClearCloseFailures", 0).put("lightMinUpdatePeriodMs", 50L)
                .put("blackClearStrategy", "alpha-black").put("blackClearStrategyVersion", 3)
                .put("receivedStateRevision", 0L).put("settledStateRevision", 0L)
                .put("releasedStateRevision", 0L).put("lastSeenManualBlackClearRequestId", 0L)
                .put("lastAcceptedManualBlackClearRequestId", 0L).put("privacyObserverEnabled", false)
                .put("privacyObserverState", "stopped").put("privacyPhase", "inactive")
                .put("rendererContractVersion", RendererContract.CONTRACT_VERSION)
                .put("rendererImplementationRevision", RendererContract.IMPLEMENTATION_REVISION)
                .put("rendererStatusSchemaVersion", RendererContract.STATUS_SCHEMA_VERSION)
                .put("rendererClearAlgorithmVersion", RendererContract.CLEAR_ALGORITHM_VERSION)
                .toString(),
        )
    }
}
