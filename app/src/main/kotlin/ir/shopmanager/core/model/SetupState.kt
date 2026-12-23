package ir.shopmanager.core.model

/**
 * What the home screen needs to know about setup. Flags come from non-secret settings plus
 * `SecretStore.contains(...)`; secret values are never read into the UI state.
 *
 * It lives in `core` because both the dashboard (which computes it) and the shared UI
 * components (which render it) need it, and `ui` must not depend on `feature`.
 */
data class SetupState(
    val storeConfigured: Boolean = false,
    val providerConfigured: Boolean = false,
    val mcpConfigured: Boolean = false,
    val terminalEnabled: Boolean = false,
) {
    /** Store connection and the model key are required; MCP and terminal are optional extras. */
    val requiredComplete: Boolean get() = storeConfigured && providerConfigured
    val allComplete: Boolean get() = requiredComplete && mcpConfigured && terminalEnabled
}
