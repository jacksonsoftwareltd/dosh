package uk.co.jacksonsoftware.dosh.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.RemoteException
import android.util.Log
import com.sunmi.peripheral.printer.InnerPrinterCallback
import com.sunmi.peripheral.printer.InnerPrinterManager
import com.sunmi.peripheral.printer.InnerResultCallback
import com.sunmi.peripheral.printer.SunmiPrinterService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import uk.co.jacksonsoftware.dosh.R
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Prints receipts on the built-in printer of SUNMI terminals (V2/V3 series). */
class SunmiPrinter(context: Context) {
    private val appContext = context.applicationContext
    private val bitcoinLogo by lazy {
        val mark = requireNotNull(appContext.getDrawable(R.drawable.receipt_bitcoin))
        Bitmap.createBitmap(LOGO_DOTS, LOGO_DOTS, Bitmap.Config.ARGB_8888).also { bitmap ->
            mark.setBounds(0, 0, bitmap.width, bitmap.height)
            mark.draw(Canvas(bitmap))
        }
    }
    @Volatile private var service: SunmiPrinterService? = null

    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private val connection = object : InnerPrinterCallback() {
        override fun onConnected(printer: SunmiPrinterService) {
            service = printer
            _available.value = true
        }

        override fun onDisconnected() {
            service = null
            _available.value = false
        }
    }

    fun bind() {
        runCatching { InnerPrinterManager.getInstance().bindService(appContext, connection) }
            .onSuccess { bound -> if (!bound) Log.i(TAG, "No SUNMI printer service on this device") }
            .onFailure { Log.i(TAG, "SUNMI printer unavailable: ${it.message}") }
    }

    suspend fun print(lines: List<ReceiptLine>) = withContext(Dispatchers.IO) {
        val printer = service ?: throw IllegalStateException("No receipt printer found")
        PRINTER_ERRORS[printer.updatePrinterState()]?.let { throw IllegalStateException(it) }
        val logo = bitcoinLogo
        withTimeout(60_000) {
            suspendCancellableCoroutine { continuation ->
                val result = object : InnerResultCallback() {
                    override fun onRunResult(isSuccess: Boolean) = Unit
                    override fun onReturnString(result: String?) = Unit

                    override fun onRaiseException(code: Int, msg: String?) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(IllegalStateException("Printer error $code: $msg"))
                        }
                    }

                    override fun onPrintResult(code: Int, msg: String?) {
                        if (!continuation.isActive) return
                        if (code == 0) continuation.resume(Unit)
                        else continuation.resumeWithException(IllegalStateException("Printer result $code: $msg"))
                    }
                }
                try {
                    printer.enterPrinterBuffer(true)
                    printer.printerInit(null)
                    printer.setAlignment(ReceiptLine.Align.CENTER.ordinal, null)
                    printer.printBitmap(logo, null)
                    printer.lineWrap(1, null)
                    for (line in lines) {
                        printer.setAlignment(line.align.ordinal, null)
                        printer.sendRAWData(if (line.bold) BOLD_ON else BOLD_OFF, null)
                        printer.setFontSize(if (line.large) 32f else 24f, null)
                        printer.printText(line.text + "\n", null)
                    }
                    printer.sendRAWData(BOLD_OFF, null)
                    printer.lineWrap(4, null)
                    printer.exitPrinterBufferWithCallback(true, result)
                } catch (e: RemoteException) {
                    runCatching { printer.exitPrinterBuffer(false) }
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        }
    }

    private companion object {
        const val TAG = "SunmiPrinter"
        const val LOGO_DOTS = 96
        val BOLD_ON = byteArrayOf(0x1B, 0x45, 0x01)
        val BOLD_OFF = byteArrayOf(0x1B, 0x45, 0x00)
        val PRINTER_ERRORS = mapOf(
            3 to "Printer communication error",
            4 to "Printer is out of paper",
            5 to "Printer is overheating",
            6 to "Printer cover is open",
            7 to "Printer cutter error",
            505 to "No printer detected",
            507 to "Printer firmware update failed",
        )
    }
}
