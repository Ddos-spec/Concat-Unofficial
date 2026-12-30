package org.standalones.concat.spike

import android.content.ClipboardManager
import android.content.Context
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import uniffi.concat_mobile.EditProject
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.Engine

/** The one desktop this phone is paired with, kept on the phone. */
internal object PairedDesktop {
    private const val PREFS = "desktop_pairing"

    fun load(context: Context): DesktopPairing? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return DesktopPairing(
            host = prefs.getString("h", null) ?: return null,
            port = prefs.getInt("p", 0).takeIf { it > 0 } ?: return null,
            token = prefs.getString("t", null) ?: return null,
            fingerprint = prefs.getString("f", null) ?: return null,
        )
    }

    fun save(context: Context, pairing: DesktopPairing) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("h", pairing.host).putInt("p", pairing.port)
            .putString("t", pairing.token).putString("f", pairing.fingerprint)
            .apply()
    }

    fun forget(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

@Composable
internal fun DesktopScreen(engine: Engine, onBack: () -> Unit, onImported: (EditProject, String) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pairing by remember { mutableStateOf(PairedDesktop.load(context)) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sharedProjects by remember { mutableStateOf<List<String>>(emptyList()) }
    var chooseShared by remember { mutableStateOf(false) }
    BackHandler { onBack() }

    fun connectWith(found: DesktopPairing) {
        busy = true
        status = "Menghubungi ${found.host}..."
        scope.launch {
            val answer = withContext(Dispatchers.IO) { runCatching { DesktopLink.ping(found) } }
            busy = false
            answer.onSuccess {
                PairedDesktop.save(context, found)
                pairing = found
                status = "Terhubung ke ${found.host}."
            }.onFailure { status = "Gagal terhubung: ${it.message}" }
        }
    }

    fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { barcode ->
                val found = barcode.rawValue?.let { DesktopPairing.parse(it) }
                if (found == null) {
                    status = "QR ini bukan dari CipCit desktop."
                    return@addOnSuccessListener
                }
                connectWith(found)
            }
            .addOnFailureListener { status = "Pemindai tidak tersedia: ${it.message}" }
    }

    fun pastePairing() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        val found = DesktopPairing.parse(text)
        if (found == null) {
            status = "Papan klip tidak berisi tautan concat://pair dari desktop."
            return
        }
        connectWith(found)
    }

    fun send(target: DesktopPairing) {
        if (engine.clips().isEmpty()) {
            Toast.makeText(context, "Belum ada klip untuk dikirim.", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        status = "Menyiapkan proyek..."
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = engine.saveDesktopProject()
                    var lastPct = -1
                    DesktopLink.push(target, dir) { sent, total ->
                        val pct = ((sent * 100) / total.coerceAtLeast(1)).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            scope.launch(Dispatchers.Main) {
                                status = "Mengirim $pct%"
                            }
                        }
                    }
                }
            }
            busy = false
            status = result.fold(
                onSuccess = { "Terkirim: ${it.files} berkas, ${it.bytes / 1024} KB. Ada di desktop: ${it.path}" },
                onFailure = { "Gagal mengirim: ${it.message}" },
            )
        }
    }

    fun listShared(target:DesktopPairing){
        busy=true
        scope.launch{
            val result=withContext(Dispatchers.IO){runCatching{DesktopLink.listShared(target)}}
            busy=false
            result.onSuccess{sharedProjects=it;chooseShared=true}.onFailure{status="Gagal membaca proyek: ${it.message}"}
        }
    }
    fun receiveShared(target:DesktopPairing,id:String){
        chooseShared=false;busy=true;status="Mengunduh proyek..."
        scope.launch{
            val result=withContext(Dispatchers.IO){runCatching{DesktopLink.pullShared(target,id,java.io.File(context.filesDir,"received-projects"))}}
            busy=false
            result.onSuccess{status="Proyek diterima dan checksum cocok: ${it.name}. Dokumen asli disimpan; buka kembali di desktop untuk fitur yang belum didukung Android."}
                .onFailure{status="Gagal menerima proyek: ${it.message}"}
        }
    }
    if(chooseShared){
        androidx.compose.material3.AlertDialog(onDismissRequest={chooseShared=false},title={Text("Proyek yang dibagikan")},text={
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth()){
                if(sharedProjects.isEmpty())item{Text("Belum ada proyek di outbox desktop")}
                items(sharedProjects.size){index->val id=sharedProjects[index]
                    androidx.compose.material3.TextButton(onClick={pairing?.let{receiveShared(it,id)}}){Text(id)}
                }
            }
        },confirmButton={androidx.compose.material3.TextButton(onClick={chooseShared=false}){Text("Tutup")}})
    }

    fun shareZip() {
        if (engine.clips().isEmpty()) {
            Toast.makeText(context, "Belum ada klip untuk dikirim.", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        scope.launch {
            val zip = withContext(Dispatchers.IO) { runCatching { DesktopShare.zipProject(context, engine.saveDesktopProject()) } }
            busy = false
            zip.onSuccess { context.startActivity(DesktopShare.chooser(it)) }
                .onFailure { status = it.message ?: "Gagal menyiapkan proyek." }
        }
    }

    fun performSaveToDownloads() {
        if (engine.clips().isEmpty()) {
            Toast.makeText(context, "Belum ada klip untuk disimpan.", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        status = "Menyimpan ZIP proyek untuk kabel USB..."
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { DesktopShare.saveZipToDownloads(context, engine.saveDesktopProject()) }
            }
            busy = false
            status = saved.fold(
                onSuccess = { "Tersimpan di $it. Salin lewat kabel USB lalu ekstrak di CipCit desktop." },
                onFailure = { "Gagal menyimpan ke Download: ${it.message}" },
            )
        }
    }

    val packageSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        status = "Menulis berkas proyek..."
        val project = engine.exportProject()
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri, "wt").use { sink ->
                        requireNotNull(sink) { "Lokasi tidak bisa ditulis." }
                        sink.buffered().let { out ->
                            ProjectPackage.export(out, "Proyek CipCit", project)
                            out.flush()
                        }
                    }
                }.onFailure { runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) } }
            }
            busy = false
            status = saved.fold(
                onSuccess = { "Berkas proyek tersimpan. Buka di CipCit ponsel atau desktop." },
                onFailure = { "Gagal menyimpan: ${it.message}" },
            )
        }
    }
    val packageOpener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        status = "Membuka berkas proyek..."
        scope.launch {
            val opened = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri).use { source ->
                        requireNotNull(source) { "Berkas tidak bisa dibaca." }
                        ProjectPackage.import(source.buffered(), context.filesDir)
                    }
                }
            }
            busy = false
            opened.onSuccess { (project, name) -> onImported(project, name) }
                .onFailure { status = "Gagal membuka: ${it.message}" }
        }
    }

    val saveToDownloads = rememberPublicStorageAction(
        context = context,
        onDeniedFallback = {
            Toast.makeText(context, "Izin penyimpanan dibutuhkan untuk menyimpan ZIP ke Download/CipCit.", Toast.LENGTH_LONG).show()
        },
        onGranted = { performSaveToDownloads() },
    )

    Column(
        Modifier.fillMaxSize().background(LightBg).padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("←", color = InkBlack, fontSize = 22.sp, modifier = Modifier.clickable { onBack() })
        Text("Editor desktop", color = InkBlack, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        val paired = pairing
        if (paired == null) {
            Text(
                "Di komputer, buka CipCit → File → Receive from phone (QR) (atau Settings → Automation). " +
                    "QR muncul di layar. Pastikan ponsel & komputer di Wi-Fi yang sama.",
                color = MutedGray,
                fontSize = 14.sp,
            )
            DesktopButton("Pindai QR desktop", enabled = !busy) { scan() }
            DesktopButton("Tempel tautan pairing", enabled = !busy, filled = false) { pastePairing() }
        } else {
            Text("Terhubung ke ${paired.host}:${paired.port}", color = InkBlack, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Proyek dikirim lewat Wi-Fi, terenkripsi, ke komputer yang sidik jarinya sudah Anda pindai.", color = MutedGray, fontSize = 14.sp)
            DesktopButton("Kirim proyek ke desktop", enabled = !busy) { send(paired) }
            DesktopButton("Terima proyek dari desktop", enabled = !busy) { listShared(paired) }
            DesktopButton("Pindai ulang QR", enabled = !busy, filled = false) { scan() }
            DesktopButton("Putuskan", enabled = !busy, filled = false) {
                PairedDesktop.forget(context)
                pairing = null
                status = null
            }
        }
        Text("Satu berkas berisi proyek beserta medianya, untuk pindah perangkat.", color = MutedGray, fontSize = 13.sp)
        DesktopButton("Simpan berkas proyek (.cipcit)", enabled = !busy, filled = false) {
            if (engine.clips().isEmpty()) status = "Belum ada klip untuk disimpan."
            else packageSaver.launch("Proyek CipCit.cipcit")
        }
        DesktopButton("Buka berkas proyek (.cipcit)", enabled = !busy, filled = false) { packageOpener.launch(arrayOf("*/*")) }
        DesktopButton("Simpan Proyek ke Download (USB)", enabled = !busy, filled = false) { saveToDownloads() }
        DesktopButton("Bagikan sebagai ZIP", enabled = !busy, filled = false) { shareZip() }
        status?.let { Text(it, color = InkBlack, fontSize = 13.sp, modifier = Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun DesktopButton(label: String, enabled: Boolean, filled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (filled) InkBlack else Color(0xFFF1F1F3))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            label,
            color = if (filled) Color.White else InkBlack,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
