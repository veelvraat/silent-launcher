package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView

/** Everything about one notification. Tapped fields become the expressions of a new filter. */
class NotificationDetailsActivity : Activity() {
    private var lines = emptyList<DetailLine>()
    private var fields = emptyMap<String, String>()
    private lateinit var expressions: ViewGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val details = Notifications.details(intent.getStringExtra(EXTRA_KEY).orEmpty())
        // Later, such as after turning the screen, the filter being made is worth keeping.
        if (details == null && savedInstanceState == null) {
            toast(R.string.notification_gone)
            return finish()
        }
        lines = details.orEmpty()
        fields = lines.fields()
        setContentView(R.layout.activity_notification_details)
        findViewById<View>(R.id.root).padForSystemBars(keyboard = true)
        findViewById<TextView>(R.id.label).text = intent.getStringExtra(EXTRA_LABEL)
        findViewById<View>(R.id.copy).setOnClickListener {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, lines.text()))
        }
        expressions = findViewById(R.id.expressions)
        val list = findViewById<ViewGroup>(R.id.details)
        for (line in lines) {
            val view = layoutInflater.inflate(R.layout.item_detail, list, false) as TextView
            view.text = line.toString()
            if (line.path != null && line.value != null) {
                view.setOnClickListener { add(Expression.forValue(line.path, line.value)) }
            }
            list.addView(view)
        }
        findViewById<View>(R.id.add_important).setOnClickListener { save(important = true) }
        findViewById<View>(R.id.add_hidden).setOnClickListener { save(important = false) }
        savedInstanceState?.getStringArrayList(STATE)?.forEach { add(Expression(it)) }
        showFilter()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::expressions.isInitialized) outState.putStringArrayList(STATE, ArrayList(all().map { it.text }))
    }

    private fun rows() = (0 until expressions.childCount).map(expressions::getChildAt)
    private fun all() = rows().map(::expressionIn)

    private fun expressionIn(row: View) =
        Expression("${row.findViewById<TextView>(R.id.sign).text}${row.findViewById<TextView>(R.id.expression).text}")

    private fun add(expression: Expression) {
        val row = layoutInflater.inflate(R.layout.item_expression, expressions, false)
        val sign = row.findViewById<TextView>(R.id.sign)
        fun showSign(value: String) {
            sign.text = value
            sign.contentDescription = getString(if (value == "+") R.string.must_match else R.string.must_not_match)
            showResult(row)
        }
        row.findViewById<EditText>(R.id.expression).apply {
            setText(expression.text.drop(1))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = showResult(row)
            })
        }
        showSign(expression.text.take(1))
        sign.setOnClickListener { showSign(if (sign.text.toString() == "+") "-" else "+") }
        row.findViewById<View>(R.id.remove).setOnClickListener {
            expressions.removeView(row)
            showFilter()
        }
        expressions.addView(row)
        showFilter()
        row.post { row.requestRectangleOnScreen(android.graphics.Rect(0, 0, row.width, row.height)) }
    }

    /** Tells whether the expression is true for this notification. */
    private fun showResult(row: View) {
        val expression = expressionIn(row)
        row.findViewById<TextView>(R.id.result).setText(
            when {
                !expression.isValid -> R.string.expression_invalid
                expression.matches(fields) -> R.string.expression_true
                else -> R.string.expression_false
            }
        )
    }

    private fun showFilter() {
        findViewById<View>(R.id.filter).visibility = if (expressions.childCount == 0) View.GONE else View.VISIBLE
        findViewById<View>(R.id.filter_hint).visibility = if (expressions.childCount == 0) View.VISIBLE else View.GONE
    }

    private fun save(important: Boolean) {
        val invalid = rows().firstOrNull { !expressionIn(it).isValid }
        if (invalid != null) {
            invalid.findViewById<View>(R.id.expression).requestFocus()
            return toast(R.string.expression_invalid)
        }
        val filter = NotificationFilter(all(), important)
        ConfigStore(this).update { it.copy(filters = (it.filters + filter).distinct()) }
        toast(R.string.filter_added)
        // It would stay open on the home screen.
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(expressions.windowToken, 0)
        finish()
    }

    companion object {
        private const val EXTRA_KEY = "key"
        private const val EXTRA_LABEL = "label"
        private const val STATE = "expressions"

        fun intent(context: Context, entry: NotificationEntry, label: String): Intent =
            Intent(context, NotificationDetailsActivity::class.java)
                .putExtra(EXTRA_KEY, entry.key).putExtra(EXTRA_LABEL, label)
    }
}
