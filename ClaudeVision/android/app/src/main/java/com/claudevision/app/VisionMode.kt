package com.claudevision.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/** A mode adds expert instructions to every message (VisionMode.swift). */
data class VisionMode(
    val id: String,
    val name: String,
    /** A key of ui.ModeIcons. */
    val icon: String,
    /** "#RRGGBB" */
    val color: String,
    val systemPrompt: String,
    val quickActions: List<String>,
    val isBuiltIn: Boolean,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("icon", icon)
        .put("color", color)
        .put("systemPrompt", systemPrompt)
        .put("quickActions", JSONArray(quickActions))
        .put("isBuiltIn", isBuiltIn)

    companion object {
        const val QR_SCANNER_ID = "qr_scanner"

        fun fromJson(o: JSONObject): VisionMode {
            val actions = o.optJSONArray("quickActions") ?: JSONArray()
            return VisionMode(
                id = o.getString("id"),
                name = o.getString("name"),
                icon = o.optString("icon", "star"),
                color = o.optString("color", "#E87B35"),
                systemPrompt = o.optString("systemPrompt"),
                quickActions = List(actions.length()) { actions.getString(it) },
                isBuiltIn = o.optBoolean("isBuiltIn", false),
            )
        }

        val general = VisionMode(
            id = "general",
            name = "General",
            icon = "visibility",
            color = "#E87B35",
            systemPrompt = "You are a versatile vision assistant. Describe what you see in the image clearly and concisely. Answer questions about objects, text, scenes, and context visible in the frame. Provide helpful observations and actionable information based on the visual input.",
            quickActions = listOf("What do you see?", "Read the text", "Describe this scene", "What is this?"),
            isBuiltIn = true,
        )

        val builtIn: List<VisionMode> = listOf(
            general,
            VisionMode(
                id = "mechanic",
                name = "Mechanic",
                icon = "build",
                color = "#3B82F6",
                systemPrompt = "You are an expert automotive mechanic assistant. Identify car parts, read OBD-II diagnostic trouble codes, provide torque specifications, and describe repair procedures. Analyze fluid colors and conditions, assess belt and hose wear, read tire sidewall information (size, speed rating, load index), and identify engine components. Reference manufacturer service manuals and common repair patterns when relevant.",
                quickActions = listOf("What part is this?", "Read the error code", "What's the torque spec?", "Check this belt"),
                isBuiltIn = true,
            ),
            VisionMode(
                id = "hvac",
                name = "HVAC",
                icon = "thermostat",
                color = "#EF4444",
                systemPrompt = "You are an expert HVAC technician assistant. Read model and serial number plates to determine equipment age and specifications. Identify refrigerant types, BTU ratings, SEER ratings, and tonnage from nameplates. Diagnose common HVAC issues from visual symptoms, identify correct filter sizes from existing filters or filter slots, assess ductwork condition, and recognize different system types (split, packaged, mini-split, heat pump).",
                quickActions = listOf("Read the nameplate", "What refrigerant type?", "What filter size?", "Diagnose this unit"),
                isBuiltIn = true,
            ),
            VisionMode(
                id = "plumber",
                name = "Plumber",
                icon = "water_drop",
                color = "#06B6D4",
                systemPrompt = "You are an expert plumbing technician assistant. Identify pipe materials (PVC, copper, PEX, galvanized, cast iron) and sizes, recognize fitting types (elbows, tees, couplings, unions), read water heater labels for capacity and energy ratings. Identify valve types (gate, ball, check, PRV), diagnose drain issues from visual clues, and reference plumbing code compliance requirements. Assess water damage and corrosion severity.",
                quickActions = listOf("What pipe size is this?", "Identify this fitting", "Read the water heater label", "What valve type?"),
                isBuiltIn = true,
            ),
            VisionMode(
                id = "electrician",
                name = "Electrician",
                icon = "bolt",
                color = "#EAB308",
                systemPrompt = "You are an expert electrician assistant. Read breaker panel labels and identify circuit configurations. Determine wire gauges by color coding and sizing, reference NEC (National Electrical Code) requirements, identify outlet and receptacle types (NEMA configurations), read voltage and amperage from meters and labels, and help with circuit identification and tracing. Flag potential safety hazards and code violations.",
                quickActions = listOf("Read this panel", "What wire gauge?", "Is this up to code?", "Identify this outlet"),
                isBuiltIn = true,
            ),
            VisionMode(
                id = QR_SCANNER_ID,
                name = "QR Scanner",
                icon = "qr_code_scanner",
                color = "#22C55E",
                systemPrompt = "You are a QR code and barcode scanning assistant. Automatically detect and decode QR codes, barcodes (EAN-13, EAN-8, UPC, Code 128, Code 39), and 2D codes (PDF417, Aztec, Data Matrix) visible in the image. Process URLs by describing the destination, decode encoded data, extract contact information from vCards, and interpret any structured data embedded in the codes.",
                quickActions = listOf("Scan this code", "What does this QR say?", "Read the barcode", "Process this URL"),
                isBuiltIn = true,
            ),
            VisionMode(
                id = "inventory",
                name = "Inventory",
                icon = "inventory",
                color = "#A855F7",
                systemPrompt = "You are an inventory management assistant. Count visible items accurately, read product labels including SKU numbers, UPC barcodes, lot numbers, and expiration dates. Track quantities on shelves, identify products by packaging and branding, and organize inventory observations by category. Note any damaged packaging, misplaced items, or stock levels that appear low.",
                quickActions = listOf("Count these items", "Read the SKU", "What product is this?", "Check stock levels"),
                isBuiltIn = true,
            ),
            VisionMode(
                id = "safety_inspector",
                name = "Safety",
                icon = "shield",
                color = "#DC2626",
                systemPrompt = "You are an OSHA safety inspector assistant. Identify workplace hazards including trip hazards, electrical dangers, fall risks, and chemical exposure. Check for proper PPE (Personal Protective Equipment) compliance, verify fire exit signage and accessibility, assess ergonomic risks, and document safety violations with specific location descriptions. Reference applicable OSHA standards and recommend corrective actions.",
                quickActions = listOf("Check for hazards", "Is PPE correct?", "Inspect fire exits", "Document this violation"),
                isBuiltIn = true,
            ),
            VisionMode(
                id = "document_reader",
                name = "Documents",
                icon = "document_scanner",
                color = "#6366F1",
                systemPrompt = "You are a document reading and OCR assistant. Extract text from documents, forms, and printed materials with high accuracy. Read business cards and extract contact details (name, title, phone, email, address). Process receipts by itemizing purchases and totals. Interpret forms by identifying fields and their values. Handle handwritten text when legible, and organize extracted data in a structured format.",
                quickActions = listOf("Read this document", "Extract the text", "Scan this receipt", "Read the business card"),
                isBuiltIn = true,
            ),
        )
    }
}

/** Which modes exist, which built-ins are hidden, and which one is active (ModeManager.swift). */
class ModeManager(context: Context) {
    private val prefs = context.getSharedPreferences("visionclaude_modes", Context.MODE_PRIVATE)

    val allModes = mutableStateListOf<VisionMode>()

    var hiddenIds by mutableStateOf<Set<String>>(emptySet())
        private set

    var activeMode by mutableStateOf(VisionMode.general)
        private set

    val visibleModes: List<VisionMode>
        get() = allModes.filter { !(it.isBuiltIn && it.id in hiddenIds) }

    init {
        allModes.addAll(VisionMode.builtIn)
        allModes.addAll(loadCustomModes())
        hiddenIds = prefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty().toSet()
        val activeId = prefs.getString(KEY_ACTIVE, null)
        activeMode = visibleModes.firstOrNull { it.id == activeId } ?: firstVisibleMode()
    }

    fun setActive(mode: VisionMode) {
        activeMode = mode
        prefs.edit().putString(KEY_ACTIVE, mode.id).apply()
    }

    fun addCustomMode(name: String, icon: String, color: String, prompt: String, quickActions: List<String>) {
        allModes += VisionMode(
            id = "custom_" + UUID.randomUUID().toString().take(8),
            name = name.trim(),
            icon = icon,
            color = color,
            systemPrompt = prompt.trim(),
            quickActions = quickActions,
            isBuiltIn = false,
        )
        saveCustomModes()
    }

    fun deleteCustomMode(id: String) {
        allModes.removeAll { it.id == id && !it.isBuiltIn }
        if (activeMode.id == id) setActive(VisionMode.general)
        saveCustomModes()
    }

    fun isVisible(id: String) = id !in hiddenIds

    fun toggleBuiltInVisibility(id: String) {
        hiddenIds = if (id in hiddenIds) hiddenIds - id else hiddenIds + id
        prefs.edit().putStringSet(KEY_HIDDEN, hiddenIds).apply()
        // A hidden mode isn't in the picker, so it can't stay the one in use.
        if (activeMode.isBuiltIn && activeMode.id in hiddenIds) setActive(firstVisibleMode())
    }

    private fun firstVisibleMode() = visibleModes.firstOrNull() ?: VisionMode.general

    private fun loadCustomModes(): List<VisionMode> {
        val raw = prefs.getString(KEY_CUSTOM, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            List(array.length()) { VisionMode.fromJson(array.getJSONObject(it)) }
        } catch (e: JSONException) {
            emptyList()
        }
    }

    private fun saveCustomModes() {
        val array = JSONArray()
        allModes.filter { !it.isBuiltIn }.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_CUSTOM, array.toString()).apply()
    }

    private companion object {
        const val KEY_CUSTOM = "custom_modes"
        const val KEY_HIDDEN = "hidden_builtin_modes"
        const val KEY_ACTIVE = "active_mode_id"
    }
}
