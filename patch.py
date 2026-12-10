#!/usr/bin/env python3
# Numeron Vuorovahti - Euromääräinen lisä- ja palkka-arvio (ShiftAllowanceHelper) (patch.py)
#
# 1. ShiftAllowanceHelper.kt:
#    - Lisää AllowanceEuroEstimate-tietomallin sekä peruspalkan / tuntipalkan tallennuksen
#      (kuukausipalkka ÷ 163 tai suora tuntipalkka).
#    - Laskee suuntaa-antavat euromääräiset SOTE-TES-lisät (ilta 15 %, yö 40 %, lauantai 20 %,
#      sunnuntai/pyhä 100 %) sekä peruspalkan + lisien arvioidun kokonaissumman.
# 2. ShiftSummaryCardsHelper.kt:
#    - Laajentaa buildAllowanceCardView()-kortin näyttämään lisäeurot jokaisen rivin kohdalla
#      ja yhteenvedon kortin alaosassa (toimii automaattisesti sekä 3 viikon jakson että
#      kuukausiyhteenvedon näkymässä).
#    - Lisää "+ Palkka-arvio" / "Muokkaa palkkaa" -painikkeen ja BottomSheet-dialogin
#      kuukausi-/tuntipalkan ja jakajan (oletus 163) syöttöön.
# 3. values/strings.xml & values-fi/strings.xml:
#    - Lisää kaikki lokalisoidut tekstit suomeksi ja englanniksi.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


ALLOWANCE_DATA_CLASS = r'''data class AllowanceEuroEstimate(
    val hourlyRate: Double,
    val eveningEuros: Double,
    val nightEuros: Double,
    val saturdayEuros: Double,
    val sundayEuros: Double,
    val totalAllowanceEuros: Double,
    val basePayEuros: Double,
    val totalGrossEstimateEuros: Double
)
'''

ALLOWANCE_METHODS = r'''
    const val SALARY_MODE_MONTHLY = "monthly"
    const val SALARY_MODE_HOURLY = "hourly"
    const val DEFAULT_MONTHLY_DIVISOR = 163

    private const val PREF_SALARY_MODE = "allowance_salary_mode"
    private const val PREF_SALARY_VALUE = "allowance_salary_value"
    private const val PREF_MONTHLY_DIVISOR = "allowance_monthly_divisor"

    private const val RATE_EVENING = 0.15
    private const val RATE_NIGHT = 0.40
    private const val RATE_SATURDAY = 0.20
    private const val RATE_SUNDAY = 1.00

    fun getSalaryMode(context: Context): String {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(PREF_SALARY_MODE, SALARY_MODE_MONTHLY)
        return if (raw == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
    }

    fun getSalaryValue(context: Context): Double {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(PREF_SALARY_VALUE, "").orEmpty().trim().replace(",", ".")
        return raw.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() } ?: 0.0
    }

    fun getMonthlyDivisor(context: Context): Int {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(PREF_MONTHLY_DIVISOR, DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
    }

    fun saveSalarySettings(
        context: Context,
        mode: String,
        value: Double,
        monthlyDivisor: Int = DEFAULT_MONTHLY_DIVISOR
    ) {
        val safeMode = if (mode == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
        val safeDiv = monthlyDivisor.coerceIn(100, 220)
        val editor = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE).edit()
        editor.putString(PREF_SALARY_MODE, safeMode)
        editor.putInt(PREF_MONTHLY_DIVISOR, safeDiv)
        if (value > 0.0 && value.isFinite()) {
            editor.putString(PREF_SALARY_VALUE, String.format(Locale.US, "%.2f", value))
        } else {
            editor.remove(PREF_SALARY_VALUE)
        }
        editor.apply()
    }

    fun clearSalarySettings(context: Context) {
        context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(PREF_SALARY_VALUE)
            .apply()
    }

    fun resolveHourlyRate(context: Context): Double? {
        val value = getSalaryValue(context)
        if (value <= 0.0) return null
        return if (getSalaryMode(context) == SALARY_MODE_HOURLY) {
            value
        } else {
            val div = getMonthlyDivisor(context)
            value / div.toDouble()
        }
    }

    fun computeEuroEstimate(
        context: Context,
        summary: ShiftAllowanceSummary
    ): AllowanceEuroEstimate? {
        val hourly = resolveHourlyRate(context) ?: return null
        val evening = (summary.eveningMinutes / 60.0) * hourly * RATE_EVENING
        val night = (summary.nightMinutes / 60.0) * hourly * RATE_NIGHT
        val saturday = (summary.saturdayMinutes / 60.0) * hourly * RATE_SATURDAY
        val sunday = (summary.sundayMinutes / 60.0) * hourly * RATE_SUNDAY
        val totalAllow = evening + night + saturday + sunday
        val basePay = (summary.totalMinutes / 60.0) * hourly
        return AllowanceEuroEstimate(
            hourlyRate = hourly,
            eveningEuros = evening,
            nightEuros = night,
            saturdayEuros = saturday,
            sundayEuros = sunday,
            totalAllowanceEuros = totalAllow,
            basePayEuros = basePay,
            totalGrossEstimateEuros = basePay + totalAllow
        )
    }

    fun formatEuros(amount: Double, en: Boolean): String {
        val safe = if (amount.isFinite()) amount else 0.0
        val sep = if (en) "." else ","
        val formatted = String.format(Locale.US, "%,.2f", safe)
            .replace(",", " ")
            .replace(".", sep)
        return "$formatted €"
    }
'''

BUILD_ALLOWANCE_CARD_NEW = r'''    fun buildAllowanceCardView(
        context: Context,
        summary: ShiftAllowanceSummary
    ): LinearLayout {
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))
        }

        fun populate() {
            box.removeAllViews()
            val en = DemoModeHelper.isEnglish(context)
            val euroEst = ShiftAllowanceHelper.computeEuroEstimate(context, summary)
            val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
            val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
            val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
            val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
            val (posBg, posBd, posFg) = UiStyleHelper.positiveColors(context)
            val posFgColor = UiStyleHelper.parseColorCached(posFg)

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
            headerRow.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_87284bea)
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    letterSpacing = 0.06f
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            val salaryChip = TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (euroEst != null) R.string.allowance_salary_chip_edit else R.string.allowance_salary_chip_add
                )
                setTextColor(if (euroEst != null) posFgColor else accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                setPadding(UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3), UiStyleHelper.dp(context, 9), UiStyleHelper.dp(context, 3))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    showSalaryConfigDialog(context) { populate() }
                }
            }
            headerRow.addView(
                salaryChip,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = UiStyleHelper.dp(context, 6)
                }
            )
            box.addView(headerRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            var shownRows = 0
            fun addRow(label: String, mins: Int, accentHex: String, euroAmount: Double?) {
                if (mins <= 0) return
                shownRows++
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3))
                }
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached(accentHex))
                    }
                }
                r.addView(
                    dot,
                    LinearLayout.LayoutParams(UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7)).apply {
                        marginEnd = UiStyleHelper.dp(context, 8)
                    }
                )
                r.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
                val rightCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                }
                rightCol.addView(
                    TextView(context).apply {
                        text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(context, mins)
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                if (euroAmount != null) {
                    rightCol.addView(
                        TextView(context).apply {
                            text = "+${ShiftAllowanceHelper.formatEuros(euroAmount, en)}"
                            setTextColor(posFgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            gravity = Gravity.END
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                r.addView(rightCol)
                box.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            addRow(DemoModeHelper.str(context, R.string.ui_01a2b3ff), summary.eveningMinutes, "#F59E0B", euroEst?.eveningEuros)
            addRow(DemoModeHelper.str(context, R.string.ui_b9dc9dcb), summary.nightMinutes, "#A855F7", euroEst?.nightEuros)
            addRow(DemoModeHelper.str(context, R.string.ui_1ae30146), summary.saturdayMinutes, "#38BDF8", euroEst?.saturdayEuros)
            addRow(DemoModeHelper.str(context, R.string.ui_3faf5537), summary.sundayMinutes, "#F87171", euroEst?.sundayEuros)

            if (shownRows == 0) {
                box.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_b1586b5a)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 2))
                    }
                )
            }

            if (euroEst != null) {
                val euroBox = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiStyleHelper.hairlineBg(context, posBg, 10f, posBd)
                    setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
                }
                fun addEuroLine(label: String, valStr: String, boldValue: Boolean) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, UiStyleHelper.dp(context, 1), 0, UiStyleHelper.dp(context, 1))
                    }
                    row.addView(
                        TextView(context).apply {
                            text = label
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    row.addView(
                        TextView(context).apply {
                            text = valStr
                            setTextColor(if (boldValue) posFgColor else primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (boldValue) 13f else 12f)
                            setTypeface(typeface, if (boldValue) Typeface.BOLD else Typeface.NORMAL)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    euroBox.addView(row)
                }

                addEuroLine(
                    DemoModeHelper.str(context, R.string.allowance_euro_total_allowances),
                    "+${ShiftAllowanceHelper.formatEuros(euroEst.totalAllowanceEuros, en)}",
                    boldValue = true
                )
                val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(summary.totalMinutes, en)
                addEuroLine(
                    DemoModeHelper.str(context, R.string.allowance_euro_gross_estimate, totalHoursStr),
                    ShiftAllowanceHelper.formatEuros(euroEst.totalGrossEstimateEuros, en),
                    boldValue = false
                )
                val mode = ShiftAllowanceHelper.getSalaryMode(context)
                val rateStr = ShiftAllowanceHelper.formatEuros(euroEst.hourlyRate, en)
                val rateSub = if (mode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY) {
                    val mVal = ShiftAllowanceHelper.formatEuros(ShiftAllowanceHelper.getSalaryValue(context), en)
                    val div = ShiftAllowanceHelper.getMonthlyDivisor(context)
                    DemoModeHelper.str(context, R.string.allowance_euro_rate_monthly_sub, rateStr, mVal, div)
                } else {
                    DemoModeHelper.str(context, R.string.allowance_euro_rate_hourly_sub, rateStr)
                }
                euroBox.addView(
                    TextView(context).apply {
                        text = rateSub
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setPadding(0, UiStyleHelper.dp(context, 3), 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                box.addView(
                    euroBox,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = UiStyleHelper.dp(context, 7)
                    }
                )
            }

            if (summary.dstAdjustmentMinutes != 0) {
                val dstDeltaStr = PeriodBalanceManager.formatSignedExact(context, summary.dstAdjustmentMinutes)
                val dstSeasonLabel = if (summary.dstAdjustmentMinutes > 0) {
                    DemoModeHelper.str(context, R.string.ui_125a56dc)
                } else {
                    DemoModeHelper.str(context, R.string.ui_e266d7a5)
                }
                val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                box.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.dst_change_included, dstDeltaStr, dstSeasonLabel)
                        setTextColor(UiStyleHelper.parseColorCached(iFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                        setPadding(
                            UiStyleHelper.dp(context, 10),
                            UiStyleHelper.dp(context, 5),
                            UiStyleHelper.dp(context, 10),
                            UiStyleHelper.dp(context, 5)
                        )
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = UiStyleHelper.dp(context, 6)
                    }
                )
            }

            box.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_ac99151d)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setPadding(0, UiStyleHelper.dp(context, 7), 0, 0)
                }
            )
        }

        populate()
        return box
    }

    private fun showSalaryConfigDialog(context: Context, onSaved: () -> Unit) {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)

        var selectedMode = ShiftAllowanceHelper.getSalaryMode(context)
        val initialVal = ShiftAllowanceHelper.getSalaryValue(context)
        val initialDiv = ShiftAllowanceHelper.getMonthlyDivisor(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 10))
        }
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_dialog_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_dialog_sub)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 12))
            }
        )

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
        }
        val btnMonthly = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_mode_monthly)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val btnHourly = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_mode_hourly)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(typeface, Typeface.BOLD)
        }
        modeRow.addView(btnMonthly, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 38), 1f).apply { marginEnd = UiStyleHelper.dp(context, 6) })
        modeRow.addView(btnHourly, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 38), 1f))
        root.addView(modeRow)

        val lblAmount = TextView(context).apply {
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
        }
        root.addView(lblAmount)

        val editAmount = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 10))
            if (initialVal > 0.0) {
                val sep = if (en) "." else ","
                setText(String.format(java.util.Locale.US, "%.2f", initialVal).replace(".", sep))
            }
        }
        root.addView(editAmount, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = UiStyleHelper.dp(context, 10) })

        val divisorSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        divisorSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_label)
                setTextColor(secondaryColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 4))
            }
        )
        val editDivisor = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(primaryColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.hairlineBg(context, altBg, 10f)
            setPadding(UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8), UiStyleHelper.dp(context, 12), UiStyleHelper.dp(context, 8))
            setText(initialDiv.toString())
        }
        divisorSection.addView(editDivisor, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = UiStyleHelper.dp(context, 4) })
        divisorSection.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_divisor_hint)
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 10))
            }
        )
        root.addView(divisorSection)

        fun updateModeUi() {
            val isMonthly = selectedMode == ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            btnMonthly.background = if (isMonthly) {
                UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            }
            btnMonthly.setTextColor(if (isMonthly) UiStyleHelper.parseColorCached(iFg) else secondaryColor)

            btnHourly.background = if (!isMonthly) {
                UiStyleHelper.rippleHairlineBg(context, iBg, 10f, strokeHex = iBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            }
            btnHourly.setTextColor(if (!isMonthly) UiStyleHelper.parseColorCached(iFg) else secondaryColor)

            lblAmount.text = DemoModeHelper.str(
                context,
                if (isMonthly) R.string.allowance_salary_amount_monthly else R.string.allowance_salary_amount_hourly
            )
            editAmount.hint = if (isMonthly) "2850" else "17,50"
            divisorSection.visibility = if (isMonthly) View.VISIBLE else View.GONE
        }

        btnMonthly.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            selectedMode = ShiftAllowanceHelper.SALARY_MODE_MONTHLY
            updateModeUi()
        }
        btnHourly.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            selectedMode = ShiftAllowanceHelper.SALARY_MODE_HOURLY
            updateModeUi()
        }
        updateModeUi()

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiStyleHelper.dp(context, 4), 0, 0)
        }
        if (initialVal > 0.0) {
            val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
            val btnClear = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.allowance_salary_clear)
                isAllCaps = false
                setTextColor(UiStyleHelper.parseColorCached(nFg))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, nBg, 10f, strokeHex = nBd)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    ShiftAllowanceHelper.clearSalarySettings(context)
                    dialog.dismiss()
                    onSaved()
                }
            }
            actionRow.addView(btnClear, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 42), 1f).apply { marginEnd = UiStyleHelper.dp(context, 8) })
        }
        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.allowance_salary_save)
            isAllCaps = false
            setTextColor(android.graphics.Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val parsed = editAmount.text?.toString().orEmpty().trim().replace(" ", "").replace(",", ".").toDoubleOrNull()
                if (parsed == null || parsed <= 0.0) {
                    Toast.makeText(context, DemoModeHelper.str(context, R.string.allowance_salary_invalid), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val div = editDivisor.text?.toString().orEmpty().trim().toIntOrNull()
                    ?: ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR
                ShiftAllowanceHelper.saveSalarySettings(context, selectedMode, parsed, div)
                dialog.dismiss()
                onSaved()
            }
        }
        actionRow.addView(btnSave, LinearLayout.LayoutParams(0, UiStyleHelper.dp(context, 42), 1f))
        root.addView(actionRow)
        dialog.show()
    }
'''

EN_STRINGS = """    <string name="allowance_salary_chip_add">+ Pay est.</string>
    <string name="allowance_salary_chip_edit">Edit pay</string>
    <string name="allowance_salary_dialog_title">PAY &amp; ALLOWANCE ESTIMATE</string>
    <string name="allowance_salary_dialog_sub">Enter your base monthly salary or hourly rate to see estimated euro amounts for evening, night, Saturday, and Sunday allowances. Stored only on this device.</string>
    <string name="allowance_salary_mode_monthly">Monthly (€/mo)</string>
    <string name="allowance_salary_mode_hourly">Hourly (€/h)</string>
    <string name="allowance_salary_amount_monthly">Base monthly salary (€)</string>
    <string name="allowance_salary_amount_hourly">Hourly rate (€/h)</string>
    <string name="allowance_salary_divisor_label">Hourly divisor</string>
    <string name="allowance_salary_divisor_hint">In Finnish SOTE-TES, the standard hourly rate divisor is 163.</string>
    <string name="allowance_salary_save">Save</string>
    <string name="allowance_salary_clear">Remove</string>
    <string name="allowance_salary_invalid">Enter a valid positive amount.</string>
    <string name="allowance_euro_total_allowances">Estimated allowances</string>
    <string name="allowance_euro_gross_estimate">Base (%1$s h) + allowances</string>
    <string name="allowance_euro_rate_monthly_sub">Hourly rate %1$s/h (%2$s/mo ÷ %3$d) • indicative gross estimate</string>
    <string name="allowance_euro_rate_hourly_sub">Hourly rate %1$s/h • indicative gross estimate</string>
"""

FI_STRINGS = """    <string name="allowance_salary_chip_add">+ Palkka-arvio</string>
    <string name="allowance_salary_chip_edit">Muokkaa palkkaa</string>
    <string name="allowance_salary_dialog_title">PALKKA- JA LISÄARVIO</string>
    <string name="allowance_salary_dialog_sub">Syötä peruskuukausipalkkasi tai tuntipalkkasi nähdäksesi suuntaa-antavan euromääräisen arvion ilta-, yö-, lauantai- ja sunnuntailisistä. Tieto tallentuu vain tälle laitteelle.</string>
    <string name="allowance_salary_mode_monthly">Kuukausipalkka (€/kk)</string>
    <string name="allowance_salary_mode_hourly">Tuntipalkka (€/h)</string>
    <string name="allowance_salary_amount_monthly">Peruspalkka (€/kk)</string>
    <string name="allowance_salary_amount_hourly">Tuntipalkka (€/h)</string>
    <string name="allowance_salary_divisor_label">Tuntipalkan jakaja</string>
    <string name="allowance_salary_divisor_hint">SOTE-TES:ssä tuntipalkan jakaja on yleensä 163.</string>
    <string name="allowance_salary_save">Tallenna</string>
    <string name="allowance_salary_clear">Poista</string>
    <string name="allowance_salary_invalid">Syötä kelvollinen positiivinen summa.</string>
    <string name="allowance_euro_total_allowances">Lisät yhteensä (arvio)</string>
    <string name="allowance_euro_gross_estimate">Peruspalkka (%1$s h) + lisät</string>
    <string name="allowance_euro_rate_monthly_sub">Tuntipalkka %1$s/h (%2$s/kk ÷ %3$d) • suuntaa-antava bruttoarvio</string>
    <string name="allowance_euro_rate_hourly_sub">Tuntipalkka %1$s/h • suuntaa-antava bruttoarvio</string>
"""


def patch_strings_xml(path: Path, block: str) -> bool:
    text, nl = read_text_keep_nl(path)
    if 'name="allowance_salary_chip_add"' in text:
        print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
        return False
    if "</resources>" not in text:
        print(f"  [VIRHE] </resources> ei löytynyt: {path}")
        return False
    new_text = text.replace("</resources>", block + "</resources>", 1)
    write_text_keep_nl(path, new_text, nl)
    print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
    return True


def patch_shift_allowance_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "data class AllowanceEuroEstimate(" not in text:
        text = ensure_import(text, "android.content.Context")
        text = ensure_import(text, "java.util.Locale")
        marker = "data class ShiftAllowanceSummary("
        idx = text.find(marker)
        if idx < 0:
            print("  [VIRHE] ShiftAllowanceSummary ei löytynyt: ShiftAllowanceHelper.kt")
            return False
        text = text[:idx] + ALLOWANCE_DATA_CLASS + "\n" + text[idx:]

    if "fun computeEuroEstimate(" not in text:
        last_brace = text.rfind("}")
        if last_brace < 0:
            print("  [VIRHE] Loppusulkua ei löytynyt: ShiftAllowanceHelper.kt")
            return False
        text = text[:last_brace].rstrip() + "\n" + ALLOWANCE_METHODS + "}\n"

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftAllowanceHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftAllowanceHelper.kt")
    return False


def patch_shift_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun showSalaryConfigDialog(" in text:
        print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
        return False

    start_marker = "    fun buildAllowanceCardView("
    end_marker = "    internal data class RangeReqEntry("
    s_idx = text.find(start_marker)
    e_idx = text.find(end_marker)
    if s_idx < 0 or e_idx < 0 or e_idx <= s_idx:
        print("  [VIRHE] buildAllowanceCardView-aluetta ei löytynyt: ShiftSummaryCardsHelper.kt")
        return False

    text = ensure_import(text, "android.text.InputType")
    text = ensure_import(text, "android.widget.EditText")
    text = ensure_import(text, "android.widget.Toast")

    s_idx = text.find(start_marker)
    e_idx = text.find(end_marker)
    text = text[:s_idx] + BUILD_ALLOWANCE_CARD_NEW + "\n" + text[e_idx:]

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, blk in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, blk):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("ShiftAllowanceHelper.kt", patch_shift_allowance_helper),
        ("ShiftSummaryCardsHelper.kt", patch_shift_summary_cards_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
