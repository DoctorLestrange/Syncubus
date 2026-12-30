package ca.pkay.rcloneexplorer.Activities


import androidx.appcompat.app.AppCompatActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import androidx.cardview.widget.CardView
import android.widget.EditText
import android.widget.CheckBox
import android.widget.Spinner
import android.widget.TimePicker
import android.content.Intent
import android.os.Bundle
import ca.pkay.rcloneexplorer.util.ThemeEngine
import ca.pkay.rcloneexplorer.R
import es.dmoral.toasty.Toasty
import com.google.android.material.floatingactionbutton.FloatingActionButton
import android.text.TextWatcher
import android.text.Editable
import android.text.format.DateFormat
import android.view.View
import android.widget.CompoundButton
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.appcompat.widget.Toolbar
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.security.VaultManager
import java.util.concurrent.Executors

class TriggerActivity : AppCompatActivity() {

    companion object {
        const val ID_EXTRA = "TRIGGER_EDIT_ID"
        private const val SAVED_TRIGGER_JSON = "saved_trigger_json"
        private const val SAVED_IS_SAVING = "saved_is_saving"
    }

    private lateinit var mTrigger: Trigger
    private lateinit var dbHandler: DatabaseHandler
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var isSaving = false
    private var mTaskList: List<Task> = ArrayList()

    private lateinit var mCardInterval: CardView
    private lateinit var mCardWeekday: CardView
    private lateinit var mCardTime: CardView

    private lateinit var mTitle: EditText
    private lateinit var mEnabled: CheckBox
    private lateinit var mType: Spinner
    private lateinit var mInterval: Spinner

    private lateinit var mWeekdayMon: CheckBox
    private lateinit var mWeekdayTue: CheckBox
    private lateinit var mWeekdayWed: CheckBox
    private lateinit var mWeekdayThu: CheckBox
    private lateinit var mWeekdayFri: CheckBox
    private lateinit var mWeekdaySat: CheckBox
    private lateinit var mWeekdaySun: CheckBox

    private lateinit var mTargetDropdown: Spinner
    private lateinit var mTimepicker: TimePicker


    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, themeConfig)
        if (VaultManager.isLocked(this)) {
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_trigger)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val actionBar = supportActionBar
        actionBar?.setDisplayHomeAsUpEnabled(true)


        mCardInterval = findViewById(R.id.intervalCard)
        mCardWeekday = findViewById(R.id.weekdaysCard)
        mCardTime = findViewById(R.id.timeCard)
        mTitle = findViewById(R.id.trigger_name_edit)
        mEnabled = findViewById(R.id.cb_is_enabled)
        mType = findViewById(R.id.triggerType)
        mInterval = findViewById(R.id.spinnerIntervals)

        mWeekdayMon = findViewById(R.id.trigger_cb_monday)
        mWeekdayTue = findViewById(R.id.trigger_cb_tuesday)
        mWeekdayWed = findViewById(R.id.trigger_cb_wednesday)
        mWeekdayThu = findViewById(R.id.trigger_cb_thursday)
        mWeekdayFri = findViewById(R.id.trigger_cb_friday)
        mWeekdaySat = findViewById(R.id.trigger_cb_saturday)
        mWeekdaySun = findViewById(R.id.trigger_cb_sunday)
        mTimepicker = findViewById(R.id.trigger_time)
        mTargetDropdown = findViewById(R.id.trigger_targets)

        dbHandler = DatabaseHandler.getInstance(applicationContext)
        mTaskList = dbHandler.allTasks
        isSaving = savedInstanceState?.getBoolean(SAVED_IS_SAVING, false) ?: false

        val extras = intent.extras
        var loadedTrigger: Trigger? = null
        if (extras != null) {
            val triggerId = extras.getLong(ID_EXTRA, 0L)
            if (triggerId != 0L) {
                loadedTrigger = dbHandler.getTrigger(triggerId)
                if (loadedTrigger == null) {
                    Toasty.error(
                        this,
                        this.resources.getString(R.string.triggeractivity_trigger_not_found)
                    ).show()
                    finish()
                    return
                }
            }
        }
        mTrigger = if (savedInstanceState != null) {
            savedInstanceState.getString(SAVED_TRIGGER_JSON)?.let {
                try {
                    Trigger.fromString(it)
                } catch (_: Exception) {
                    null
                }
            } ?: loadedTrigger ?: Trigger(Trigger.TRIGGER_ID_DOESNTEXIST)
        } else {
            loadedTrigger ?: Trigger(Trigger.TRIGGER_ID_DOESNTEXIST)
        }
        
        val saveButton = findViewById<FloatingActionButton>(R.id.saveButton)
        saveButton.isEnabled = !isSaving
        saveButton.setOnClickListener { saveTrigger() }
        setUpTargetsDropdown()

        // Todo: use KTX Extensions. https://stackoverflow.com/a/60409004
        mTitle.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) {}
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                if (!isUpdatingUi) mTrigger.title = s.toString()
            }
        })

        mEnabled.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
            if (!isUpdatingUi) mTrigger.isEnabled = isChecked
        }

        val initialTriggerType = mTrigger.type
        mType.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (isUpdatingUi) return
                if (pos == Trigger.TRIGGER_TYPE_SCHEDULE) {
                    mTrigger.type = Trigger.TRIGGER_TYPE_SCHEDULE
                } else {
                    mTrigger.type = Trigger.TRIGGER_TYPE_INTERVAL
                }

                //update ui here, because typechanges also changes displayed items.
                updateUiFromTrigger()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        //restore initial triggerstate here
        mType.setSelection(initialTriggerType)
        mWeekdayMon.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
            mTrigger.setEnabledAtDay(
                Trigger.TRIGGER_DAY_MON, isChecked
            )
        }
        mWeekdayTue.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
            mTrigger.setEnabledAtDay(
                Trigger.TRIGGER_DAY_TUE, isChecked
            )
        }
        mWeekdayWed.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
            mTrigger.setEnabledAtDay(
                Trigger.TRIGGER_DAY_WED, isChecked
            )
        }
        mWeekdayThu.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
            mTrigger.setEnabledAtDay(
                Trigger.TRIGGER_DAY_THU, isChecked
            )
        }
        mWeekdayFri.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
            mTrigger.setEnabledAtDay(
                Trigger.TRIGGER_DAY_FRI, isChecked
            )
        }
        mWeekdaySat.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
            mTrigger.setEnabledAtDay(
                Trigger.TRIGGER_DAY_SAT, isChecked
            )
        }
        mWeekdaySun.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
            mTrigger.setEnabledAtDay(
                Trigger.TRIGGER_DAY_SUN, isChecked
            )
        }
        mTimepicker.setOnTimeChangedListener { _: TimePicker?, hourOfDay: Int, minute: Int ->
            mTrigger.time = hourOfDay * 60 + minute
        }

        mInterval.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (isUpdatingUi) return
                when (pos) {
                    0 -> mTrigger.time = 15
                    1 -> mTrigger.time = 30
                    3 -> mTrigger.time = 120
                    2 -> mTrigger.time = 60
                    else -> mTrigger.time = 60
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        mTargetDropdown.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (isUpdatingUi || pos !in mTaskList.indices) return
                mTrigger.triggerTarget = mTaskList[pos].id
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        updateUiFromTrigger()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::mTrigger.isInitialized) {
            outState.putString(SAVED_TRIGGER_JSON, mTrigger.asJSON().toString())
        }
        outState.putBoolean(SAVED_IS_SAVING, isSaving)
    }

    override fun onDestroy() {
        ioExecutor.shutdown()
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    /**
     * Set up Task-Target Dropdown
     */
    private fun setUpTargetsDropdown() {
        val items = arrayOfNulls<String>(this.mTaskList.size)
        for (i in this.mTaskList.indices) {
            items[i] = this.mTaskList[i].title
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        mTargetDropdown.adapter = adapter
    }

    private var isUpdatingUi = false

    private fun updateUiFromTrigger() {
        isUpdatingUi = true
        try {
            if (DateFormat.is24HourFormat(this)) {
                mTimepicker.setIs24HourView(true)
            }
            mCardInterval.visibility = View.GONE
            mCardWeekday.visibility = View.GONE
            mCardTime.visibility = View.GONE
            if (mTitle.text.toString() != mTrigger.title) {
                mTitle.setText(mTrigger.title)
            }
            mEnabled.isChecked = mTrigger.isEnabled

            // seconds if time is schedule, otherwise minutes (as in interval).
            val timeValue = mTrigger.time
            if (mTrigger.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
                mCardWeekday.visibility = View.VISIBLE
                mCardTime.visibility = View.VISIBLE
                mWeekdayMon.isChecked = mTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_MON)
                mWeekdayTue.isChecked = mTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_TUE)
                mWeekdayWed.isChecked = mTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_WED)
                mWeekdayThu.isChecked = mTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_THU)
                mWeekdayFri.isChecked = mTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_FRI)
                mWeekdaySat.isChecked = mTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_SAT)
                mWeekdaySun.isChecked = mTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_SUN)
                mTimepicker.hour = timeValue / 60
                mTimepicker.minute = timeValue % 60
            } else {
                mCardInterval.visibility = View.VISIBLE
                when (timeValue) {
                    15 -> mInterval.setSelection(0)
                    30 -> mInterval.setSelection(1)
                    120 -> mInterval.setSelection(3)
                    60 -> mInterval.setSelection(2)
                    else -> mInterval.setSelection(2)
                }
            }

            val matchingIndex = mTaskList.indexOfFirst { it.id == mTrigger.triggerTarget }
            if (matchingIndex >= 0) {
                mTargetDropdown.setSelection(matchingIndex)
            } else {
                mTargetDropdown.setSelection(AdapterView.INVALID_POSITION)
            }
        } finally {
            isUpdatingUi = false
        }
    }

    private fun checkTaskExistence(): Boolean {
        if (mTaskList.isEmpty()) {
            Toasty.error(this, this.resources.getString(R.string.trigger_save_notasks)).show()
            return false
        }
        return true
    }

    private fun saveTrigger() {
        // check if title is set
        if (mTrigger.title.isBlank()) {
            Toasty.error(this, this.resources.getString(R.string.trigger_save_notitle)).show()
            return
        }

        // check if target task is set and still exists
        if (!checkTaskExistence()) {
            return
        }
        if (mTaskList.none { it.id == mTrigger.triggerTarget }) {
            val selectedPos = mTargetDropdown.selectedItemPosition
            if (selectedPos in mTaskList.indices) {
                mTrigger.triggerTarget = mTaskList[selectedPos].id
            } else {
                Toasty.error(this, this.resources.getString(R.string.trigger_save_notasks)).show()
                return
            }
        }
        if (isSaving) return
        isSaving = true
        findViewById<FloatingActionButton>(R.id.saveButton)?.isEnabled = false
        val triggerSnapshot = Trigger(mTrigger.id).apply {
            title = mTrigger.title
            isEnabled = mTrigger.isEnabled
            setWeekdays(mTrigger.getWeekdays().toByte())
            time = mTrigger.time
            triggerTarget = mTrigger.triggerTarget
            type = mTrigger.type
        }
        val appCtx = applicationContext
        ioExecutor.execute {
            val saved = if (triggerSnapshot.id == Trigger.TRIGGER_ID_DOESNTEXIST) {
                dbHandler.createTrigger(triggerSnapshot)
            } else {
                dbHandler.updateTrigger(triggerSnapshot)
                triggerSnapshot
            }
            VaultManager.syncTasksToVault(appCtx)
            runOnUiThread {
                mTrigger = saved
                TriggerService(appCtx).queueSingleTrigger(saved)
                if (!isFinishing && !isDestroyed) {
                    finish()
                }
            }
        }
    }
}