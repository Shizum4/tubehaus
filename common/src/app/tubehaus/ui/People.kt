// The people on one device: adding someone, and the PIN asked before switching to a person who set one
package app.tubehaus.ui

import app.tubehaus.data.ViewerProfile
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.tubehaus.data.Store

/** a person's name as shown ("" is the first person) */
fun personLabel(app: AppState, entry: String): String {
    val p = app.store.people.value
    return if (entry.isEmpty()) p.firstName.ifEmpty { tr("First person") } else Store.personName(entry)
}

/** switches to [id], asking for their PIN first when they set one; [done] after it switched */
@Composable
fun PersonSwitch(app: AppState, id: String?, cancel: () -> Unit, done: () -> Unit = {}) {
    if (id == null) return
    if (!app.store.hasPin(id) || id == app.store.people.value.current) {
        androidx.compose.runtime.LaunchedEffect(id) { app.switchPerson(id); done() }
        return
    }
    val who = app.store.people.value.names.firstOrNull { Store.personId(it) == id }?.let { personLabel(app, it) } ?: ""
    PinDialog(app, tr("PIN for {n}").replace("{n}", who), cancel) { pin ->
        if (app.store.pinOk(id, pin)) { app.switchPerson(id); done(); true } else false
    }
}

/** four to eight digits; [check] says whether it was right (wrong: the box empties and says so) */
@Composable
fun PinDialog(app: AppState, title: String, cancel: () -> Unit, check: (String) -> Boolean) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                pin, { pin = it.filter(Char::isDigit).take(8); wrong = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(tr("PIN")) }, isError = wrong,
                supportingText = if (wrong) ({ Text(tr("Wrong PIN")) }) else null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
        },
        confirmButton = {
            TextButton(enabled = pin.length >= 4, onClick = { if (!check(pin)) { wrong = true; pin = "" } }) { Text(tr("OK")) }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(tr("Cancel")) } },
    )
}

/** a new PIN for the person using the app now, typed twice; or none, which takes theirs away */
@Composable
fun SetPinDialog(app: AppState, close: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val me = app.store.people.value.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text(tr("PIN for {n}").replace("{n}", personLabel(app, app.store.people.value.names.firstOrNull { Store.personId(it) == me } ?: ""))) },
        text = {
            Column {
                Text(tr("Asked before switching to you, so others can't open your library"), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    pin, { pin = it.filter(Char::isDigit).take(8) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(tr("PIN")) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                OutlinedTextField(
                    again, { again = it.filter(Char::isDigit).take(8) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(tr("PIN again")) }, isError = again.length >= 4 && again != pin,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = pin.length >= 4 && pin == again, onClick = { app.store.setPin(me, pin); app.toast(tr("PIN set")); close() }) { Text(tr("OK")) }
        },
        dismissButton = {
            if (app.store.hasPin(me)) TextButton(onClick = { app.store.setPin(me, null); app.toast(tr("PIN removed")); close() }) { Text(tr("Remove PIN")) }
            else TextButton(onClick = close) { Text(tr("Cancel")) }
        },
    )
}

/** a name for someone new; the first time, a name for the person whose library is here already too */
@Composable
fun AddPersonDialog(app: AppState, close: () -> Unit) {
    val p = app.store.people.value
    var name by remember { mutableStateOf("") }
    var first by remember { mutableStateOf(p.firstName) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(tr("Add a person")) },
        text = {
            Column {
                if (p.names.isEmpty()) {
                    Text(tr("Your name (the library on this device now)"), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(first, { first = it.take(30) }, Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(12.dp))
                }
                Text(tr("Their name"), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it.take(30).replace(":", "") }, Modifier.fillMaxWidth(), singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                if (p.names.isEmpty()) app.store.people.update { it.copy(firstName = first.trim()) }
                val id = app.store.addPerson(name.trim())
                close()
                app.switchPerson(id)
                app.toast(tr("Now using the app: {n}").replace("{n}", name.trim()))
            }) { Text(tr("Add")) }
        },
        dismissButton = { TextButton(onClick = close) { Text(tr("Cancel")) } },
    )
}

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
@Composable
fun ViewerAvatar(name: String, photo: String, size: Int, description: String? = null) {
    val image = androidx.compose.runtime.remember(photo) {
        if (!photo.startsWith("data:image/jpeg;base64,") || photo.length > 48000) null
        else runCatching { kotlin.io.encoding.Base64.decode(photo.substringAfter(',')) }.getOrNull()
    }
    androidx.compose.foundation.layout.Box(
        Modifier.size(size.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        if (image != null) coil3.compose.AsyncImage(image, description, Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Text(name.trim().take(1).uppercase().ifEmpty { "Y" },
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun ViewerProfileButton(app: AppState) {
    val library by app.store.lib.state.collectAsState()
    val people by app.store.people.state.collectAsState()
    val profile = library.profile
    val name = profile?.name ?: people.names.firstOrNull { Store.personId(it) == people.current }
        ?.let { personLabel(app, it) } ?: people.firstName.ifBlank { "You" }
    val photo = profile?.avatar.orEmpty()
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    androidx.compose.material3.IconButton(onClick = { menu = true },
        modifier = Modifier.semantics { contentDescription = "Profile: $name" }) {
        ViewerAvatar(name, photo, 32)
    }
    if (menu) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { menu = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            androidx.compose.material3.Surface(
                modifier = Modifier.padding(16.dp).widthIn(max = 480.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ViewerAvatar(name, photo, 50)
                        Text(name, Modifier.weight(1f).padding(start = 14.dp), style = MaterialTheme.typography.titleLarge)
                        androidx.compose.material3.IconButton(onClick = { menu = false }) { Icon(Sym.Close.outline, "Close profile") }
                    }
                    ProfileAction(Sym.Person, "Edit profile") { menu = false; editing = true }
                    ProfileAction(Sym.History, tr("History")) { menu = false; app.go(Screen.History) }
                    ProfileAction(Sym.Settings, tr("Settings")) { menu = false; app.go(Screen.Settings) }
                    ProfileAction(Sym.Language, tr("Language & region")) { menu = false; app.go(Screen.SettingsPage("language")) }
                }
            }
        }
    }
    if (editing) {
        var draftName by remember { mutableStateOf(name) }
        var draftPhoto by remember { mutableStateOf(photo) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Edit profile") },
            text = {
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                    ViewerAvatar(draftName, draftPhoto, 64)
                    if (app.platform.canPickProfilePhoto) TextButton(
                        onClick = { app.platform.pickProfilePhoto { if (it != null) draftPhoto = it } },
                    ) { Text("Choose photo") }
                    if (draftPhoto.isNotEmpty()) TextButton(onClick = { draftPhoto = "" }) {
                        Text("Remove photo")
                    }
                    OutlinedTextField(draftName, { draftName = it.take(40) },
                        label = { Text("Display name") }, singleLine = true)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        ProfilePicker(app) { HomeCtl.changed() }
                        Text("Recommendation profile")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = draftName.isNotBlank(), onClick = {
                    app.store.setViewerProfile(ViewerProfile(draftName.trim(), draftPhoto))
                    editing = false
                }) { Text(tr("Save")) }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun ProfileAction(icon: Symbol, title: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tvClickable(RoundedCornerShape(14.dp), onClick = action)
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon.outline, null)
        Text(title, Modifier.padding(start = 16.dp))
    }
}
