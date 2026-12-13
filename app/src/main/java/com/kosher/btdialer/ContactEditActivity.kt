package com.kosher.btdialer

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import android.media.RingtoneManager
import java.util.UUID

/** הוספה ועריכה של איש קשר: שם, מספר, תמונה (גלריה/מצלמה), מועדף וצליל אישי */
class ContactEditActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_NUMBER = "number"
    }

    private var contact: Contact? = null
    private var newPhoto: Bitmap? = null
    private var removePhoto = false
    private var ringtone: String? = null

    private lateinit var photoView: ImageView
    private lateinit var nameEdit: EditText
    private lateinit var numberEdit: EditText
    private lateinit var favBox: CheckBox
    private lateinit var ringText: TextView

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { PhotoUtil.fromUri(this, it) }?.let { setPhoto(it) }
            ?: uri?.let { toast("לא הצלחתי לטעון את התמונה") }
    }

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp: Bitmap? ->
        bmp?.let { setPhoto(it) }
    }

    private val pickRingtone = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            ringtone = uri?.toString()
            renderRingtone()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_contact_edit)

        photoView = findViewById(R.id.e_photo)
        nameEdit = findViewById(R.id.e_name)
        numberEdit = findViewById(R.id.e_number)
        favBox = findViewById(R.id.e_fav)
        ringText = findViewById(R.id.e_ringtone_value)

        contact = intent.getStringExtra(EXTRA_ID)?.let { Contacts.get(this, it) }
        contact?.let {
            nameEdit.setText(it.name)
            numberEdit.setText(it.number)
            favBox.isChecked = it.favorite
            ringtone = it.ringtone
        } ?: intent.getStringExtra(EXTRA_NUMBER)?.let { numberEdit.setText(it) }

        findViewById<TextView>(R.id.e_title).text = if (contact == null) "איש קשר חדש" else "עריכת איש קשר"
        findViewById<Button>(R.id.btn_delete).visibility = if (contact == null) View.GONE else View.VISIBLE

        findViewById<Button>(R.id.btn_gallery).setOnClickListener {
            runCatching { pickImage.launch("image/*") }.onFailure { toast("אין גלריה זמינה במכשיר") }
        }
        findViewById<Button>(R.id.btn_camera).setOnClickListener {
            runCatching { takePhoto.launch(null) }.onFailure { toast("אין מצלמה זמינה במכשיר") }
        }
        findViewById<Button>(R.id.btn_remove_photo).setOnClickListener {
            newPhoto = null; removePhoto = true; renderPhoto()
        }
        findViewById<View>(R.id.e_ringtone).setOnClickListener {
            runCatching { pickRingtone.launch(Ringer.pickerIntent("צליל למתקשר הזה", ringtone)) }
                .onFailure { toast("בחירת צלצול לא זמינה במכשיר") }
        }
        findViewById<Button>(R.id.btn_ring_default).setOnClickListener { ringtone = null; renderRingtone() }
        findViewById<Button>(R.id.btn_save).setOnClickListener { save() }
        findViewById<Button>(R.id.btn_delete).setOnClickListener { confirmDelete() }
        findViewById<Button>(R.id.btn_cancel).setOnClickListener { finish() }
        nameEdit.doAfterTextChanged { if (newPhoto == null) renderPhoto() }

        renderPhoto()
        renderRingtone()
    }

    private fun setPhoto(b: Bitmap) {
        newPhoto = b; removePhoto = false; renderPhoto()
    }

    private fun renderPhoto() {
        val size = (140 * resources.displayMetrics.density).toInt()
        val name = nameEdit.text.toString().ifBlank { "?" }
        val bmp = when {
            newPhoto != null -> PhotoUtil.circle(newPhoto!!, size)
            !removePhoto && contact != null -> Contacts.avatar(this, contact, name, size)
            else -> PhotoUtil.initials(name, size)
        }
        photoView.setImageBitmap(bmp)
    }

    private fun renderRingtone() {
        ringText.text = if (ringtone == null) "כמו הצלצול הכללי" else Ringer.title(this, ringtone)
    }

    private fun save() {
        val name = nameEdit.text.toString().trim()
        val number = numberEdit.text.toString().trim()
        if (name.isEmpty()) { nameEdit.error = "יש להזין שם"; return }
        if (number.isEmpty()) { numberEdit.error = "יש להזין מספר"; return }
        val c = contact ?: Contact(UUID.randomUUID().toString(), name, number)
        c.name = name
        c.number = number
        c.favorite = favBox.isChecked
        c.ringtone = ringtone
        Contacts.save(this, c)
        if (removePhoto) PhotoUtil.delete(this, c.id)
        newPhoto?.let { PhotoUtil.save(this, c.id, it) }
        Widgets.updateAll(this)
        toast("נשמר")
        finish()
    }

    private fun confirmDelete() {
        val c = contact ?: return
        AlertDialog.Builder(this)
            .setTitle("למחוק את ${c.name}?")
            .setPositiveButton("מחק") { _, _ ->
                Contacts.delete(this, c.id)
                Widgets.updateAll(this)
                finish()
            }
            .setNegativeButton("ביטול", null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
