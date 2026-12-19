package vn.ndang.aovcollector

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast

/**
 * "Mã mời sự kiện" in the box beside the panel: the code, the event, and the Garena accounts kept for events only,
 * intentionally not tied to Accounts/UID. Passwords are typed in a masked field and passed only to the Android
 * Keystore store. Its account list and the account form are pages of the same box.
 */
internal class EventInviteDialog(
    private val service: CollectorService,
    private val sheet: SideSheet,
    private val selectTask: (String) -> Boolean
) {
    private val c: Context = service

    /** Pages of the box under this task's page (the task list): a change to the accounts makes the rest again. */
    private val base = sheet.depth
    private var codeDraft: String = EventInviteAccounts.loadCode(service).orEmpty()

    /** The event last chosen, kept apart from the encrypted accounts and code: only names shown in the game. */
    private val prefs = service.getSharedPreferences("event-code", Context.MODE_PRIVATE)

    private fun dp(n: Int) = Ui.dp(c, n)

    private fun savedRecipe(): EventCodeRecipe = try {
        EventCodeRecipe.from(prefs.getString("recipe", null)?.let { org.json.JSONObject(it) })
    } catch (_: Exception) {
        EventCodeRecipe.Anniversary
    }

    private fun radio(text: String) = RadioButton(c).apply {
        id = View.generateViewId()
        this.text = text
        textSize = 14f
        setTextColor(Ui.ink)
        buttonTintList = android.content.res.ColorStateList.valueOf(Ui.ink)
        minHeight = dp(44)
    }

    fun page(): SideSheet.Page = Ui.overGame {
        val accounts = EventInviteAccounts.list(service)
        val body = Ui.stack(c)
        val code = Ui.field(c, "Mã mời", codeDraft).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(2)
        }
        body.addView(code)
        // Which event: the shared part (accounts, Sự kiện, the list, popups) is the same for all.
        body.addView(Ui.section(c, "Sự kiện"))
        val saved = savedRecipe()
        val choices = RadioGroup(c)
        val presets = EventCodeRecipe.PRESETS.map { recipe ->
            radio(
                when (recipe) {
                    is EventCodeRecipe.Anniversary -> "Thập kỷ chung sức"
                    is EventCodeRecipe.Field -> recipe.event
                }
            ).also { choices.addView(it) } to recipe
        }
        val other = radio("Sự kiện khác").also { choices.addView(it) }
        body.addView(choices)
        val custom = Ui.stack(c)
        val savedField = saved as? EventCodeRecipe.Field
        val eventName = Ui.field(c, "Tên sự kiện như trong game", savedField?.event.orEmpty())
        val tabName = Ui.field(c, "Tab có ô nhập mã (nếu có)", savedField?.tab.orEmpty())
        val hint = Ui.field(c, "Chữ trong ô nhập", savedField?.hint ?: EventCodeRecipe.HINT)
        val submit = Ui.field(c, "Nút bên ô", savedField?.submit ?: EventCodeRecipe.SUBMIT)
        listOf(eventName, tabName, hint, submit).forEach { custom.addView(it) }
        body.addView(custom)

        fun chosen(): EventCodeRecipe? = presets.firstOrNull { it.first.isChecked }?.second ?: if (other.isChecked) {
            EventCodeRecipe.Field(
                eventName.text.toString().trim(),
                tabName.text.toString().trim(),
                hint.text.toString().trim().ifEmpty { EventCodeRecipe.HINT },
                submit.text.toString().trim().ifEmpty { EventCodeRecipe.SUBMIT }
            )
        } else {
            null
        }
        (
            presets.firstOrNull {
                it.second == saved
            }?.first ?: if (saved is EventCodeRecipe.Field) other else presets.first().first
            ).isChecked =
            true
        custom.visibility = if (other.isChecked) View.VISIBLE else View.GONE
        choices.setOnCheckedChangeListener { _, _ -> custom.visibility = if (other.isChecked) View.VISIBLE else View.GONE }
        body.addView(Ui.section(c, "Tài khoản"))
        val checked = LinkedHashMap<String, CheckBox>()
        if (accounts.isEmpty()) body.addView(Ui.text(c, "Chưa có tài khoản", 13f, Ui.muted))
        accounts.forEach { a -> checked[a.key] = Ui.checkRow(c, a.label, true).also { body.addView(it) } }
        body.addView(
            Ui.navRow(c, "Tài khoản sự kiện", accounts.size.takeIf { it > 0 }?.toString(), R.drawable.ic_panel_account) {
                codeDraft = code.text.toString().trim()
                sheet.push(manage())
            }
        )

        fun pick() {
            val value = code.text.toString().trim()
            if (!EventInviteAccounts.validCode(value)) {
                code.error = "Mã phải có 4–40 ký tự chữ/số"
                return
            }
            val recipe = chosen()
            if (recipe == null || (recipe is EventCodeRecipe.Field && GameScreens.plain(recipe.event).length < 3)) {
                eventName.error = "Gõ tên sự kiện như trong danh sách của game"
                return
            }
            val ids = checked.filterValues { it.isChecked }.keys.toList()
            if (!EventInviteAccounts.validateSelection(service, ids)) {
                Toast.makeText(c, "Chọn ít nhất một tài khoản đã lưu và còn mật khẩu hợp lệ", Toast.LENGTH_LONG).show()
                return
            }
            try {
                val fingerprint = EventInviteAccounts.saveCode(service, value)
                codeDraft = value
                prefs.edit().putString("recipe", recipe.json().toString()).apply()
                selectTask(BuiltInMacros.eventInvite(ids, fingerprint, recipe))
            } catch (e: Exception) {
                code.error = e.message ?: "Không lưu được mã"
            }
        }
        SideSheet.Page("Mã mời sự kiện", body, "Chọn", input = true, onPrimary = { pick() })
    }

    /** The accounts kept for events: tap one to change it, the bin to remove it. */
    private fun manage(): SideSheet.Page = Ui.overGame {
        val body = Ui.stack(c)
        EventInviteAccounts.list(service).forEach { account ->
            val row = LinearLayout(c).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            row.addView(Ui.navRow(c, account.label) { sheet.push(edit(account.key)) }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(
                Ui.iconButton(c, R.drawable.ic_panel_trash, "Xóa ${account.label}", Ui.danger) { sheet.push(remove(account)) },
                LinearLayout.LayoutParams(dp(44), dp(44))
            )
            body.addView(row)
        }
        body.addView(Ui.button(c, "Thêm tài khoản") { sheet.push(edit(null)) })
        // Back on the task's page, its list of accounts is made again.
        SideSheet.Page("Tài khoản sự kiện", body, onShow = null)
    }

    private fun remove(account: EventInviteAccounts.Saved): SideSheet.Page = Ui.overGame {
        val body = Ui.stack(c)
        body.addView(Ui.text(c, "Xóa ${account.label} khỏi danh sách sự kiện?", 15f))
        SideSheet.Page(
            "Xóa tài khoản",
            body,
            "Xóa",
            onPrimary = {
                try {
                    EventInviteAccounts.remove(service, account.key)
                } catch (e: Exception) {
                    Toast.makeText(c, e.message, Toast.LENGTH_LONG).show()
                }
                reopenManage()
            }
        )
    }

    /** Back to a fresh account list (and a fresh task page under it) after a change. */
    private fun reopenManage() {
        sheet.rewind(base, page(), manage())
    }

    private fun edit(key: String?): SideSheet.Page = Ui.overGame {
        val previous = key?.let { EventInviteAccounts.load(service, it) }
        val body = Ui.stack(c)
        val label = Ui.field(c, "Tên hiển thị (không bắt buộc)", previous?.label.orEmpty()).also { body.addView(it) }
        val user = Ui.field(c, "Email hoặc tên đăng nhập Garena", previous?.username.orEmpty()).also { body.addView(it) }
        val password = Ui.field(c, "Mật khẩu Garena").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }.also { body.addView(it) }
        body.addView(Ui.text(c, "Mật khẩu chỉ lưu mã hóa trên máy.", 12f, Ui.muted))
        SideSheet.Page(
            if (previous == null) "Thêm tài khoản" else "Sửa tài khoản",
            body,
            "Lưu",
            input = true,
            onPrimary = {
                try {
                    EventInviteAccounts.save(service, user.text.toString(), password.text.toString(), label.text.toString())
                    reopenManage()
                } catch (e: Exception) {
                    password.error = e.message ?: "Không lưu được tài khoản"
                }
            }
        )
    }
}
