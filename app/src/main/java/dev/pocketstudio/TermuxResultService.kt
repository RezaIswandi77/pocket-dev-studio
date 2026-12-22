package dev.pocketstudio

import android.app.IntentService
import android.content.Intent

/**
 * Receives the result PendingIntent callback from Termux RUN_COMMAND.
 * The service is private to this app and is only targeted by our explicit PendingIntent.
 */
class TermuxResultService : IntentService("TermuxResultService") {
    override fun onHandleIntent(intent: Intent?) {
        if (intent == null) return

        val result = intent.getBundleExtra(EXTRA_RESULT_BUNDLE) ?: return
        getSharedPreferences("pocket_studio", MODE_PRIVATE).edit()
            .putString("terminal_result_stdout", result.getString(EXTRA_STDOUT).orEmpty())
            .putString("terminal_result_stderr", result.getString(EXTRA_STDERR).orEmpty())
            .putInt("terminal_result_exit_code", result.getInt(EXTRA_EXIT_CODE, -1))
            .putInt("terminal_result_err", result.getInt(EXTRA_ERR, 0))
            .putString("terminal_result_errmsg", result.getString(EXTRA_ERRMSG).orEmpty())
            .putInt("terminal_result_execution_id", intent.getIntExtra(EXTRA_EXECUTION_ID, 0))
            .apply()
    }

    companion object {
        const val EXTRA_EXECUTION_ID = "execution_id"
        private const val EXTRA_RESULT_BUNDLE = "result"
        private const val EXTRA_STDOUT = "stdout"
        private const val EXTRA_STDERR = "stderr"
        private const val EXTRA_EXIT_CODE = "exitCode"
        private const val EXTRA_ERR = "err"
        private const val EXTRA_ERRMSG = "errmsg"
    }
}
