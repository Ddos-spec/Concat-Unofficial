package org.standalones.concat.spike.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Account-level credential settings, isolated from project serialization. */
@Composable
internal fun AiCreatorSuiteUi(onClose:()->Unit){
    val context=LocalContext.current
    val vault=remember{ByokKeyStore(context)};val gate=remember{PaidGate(context)}
    val scope=rememberCoroutineScope()
    var fal by remember{mutableStateOf("")};var router by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
    var profile by remember{mutableStateOf<HardwareProfile?>(null)}
    var used by remember{mutableStateOf(0L)}
    LaunchedEffect(Unit){profile=withContext(Dispatchers.IO){DeviceCapabilityProfiler.collect(context)};used=withContext(Dispatchers.IO){gate.dailyUsed()}}
    fun update(action:()->Unit){
        busy=true
        scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{action()}.isSuccess}
            status=if(ok)"Saved" else "Operation failed; check Android key storage"
            fal="";router="";busy=false
        }
    }
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={Text("AI Engine & BYOK")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            profile?.let{Text("${it.tier()} · ${it.freeRamMb} MB free · ${it.thermal}");Text("Accelerator: ${it.acceleratorVerified ?: "not verified"}")}
            Text("Today's reserved maximum: USD ${"%.6f".format(java.util.Locale.ROOT,used/1000000.0)}")
            OutlinedTextField(fal,{fal=it},label={Text("fal.ai key")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
            TextButton(enabled=!busy && fal.isNotBlank(),onClick={val value=fal;update{vault.put(Provider.FAL,value)}}){Text("Save fal.ai key")}
            TextButton(enabled=!busy,onClick={update{vault.remove(Provider.FAL)}}){Text("Remove fal.ai key")}
            OutlinedTextField(router,{router=it},label={Text("OpenRouter key")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
            TextButton(enabled=!busy && router.isNotBlank(),onClick={val value=router;update{vault.put(Provider.OPENROUTER,value)}}){Text("Save OpenRouter key")}
            TextButton(enabled=!busy,onClick={update{vault.remove(Provider.OPENROUTER)}}){Text("Remove OpenRouter key")}
            TextButton(enabled=!busy,onClick={update{gate.clear()}}){Text("Clear AI result cache")}
            if(status.isNotBlank())Text(status)
        }
    },confirmButton={TextButton(enabled=!busy,onClick=onClose){Text("Close")}})
}
