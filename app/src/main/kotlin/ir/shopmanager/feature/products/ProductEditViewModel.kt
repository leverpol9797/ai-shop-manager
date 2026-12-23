package ir.shopmanager.feature.products

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.StockStatus
import ir.shopmanager.data.local.InventoryEntryType
import ir.shopmanager.data.local.InventorySource
import ir.shopmanager.data.woo.ProductStatus
import ir.shopmanager.data.woo.WriteCheck
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Message shown after a write attempt. Success is only claimed when the store confirmed the value. */
data class EditResult(val text: String, val isSuccess: Boolean)

/**
 * One sheet in two modes: editing an existing product, or creating a new one ([isCreate]).
 * [product] is null in create mode until the store confirmed the new product.
 */
data class ProductEditUi(
    /** The product as last confirmed; updated only after a verified write. */
    val product: Product?,
    val isCreate: Boolean = false,
    val nameText: String = "",
    val descriptionText: String = "",
    val statusText: String = "",
    val priceText: String,
    val stockText: String,
    val manageStock: Boolean = false,
    val saving: Boolean = false,
    val result: EditResult? = null,
    /** Set after a confirmed write so the caller can replace its stale copy; cleared by [ProductEditViewModel.consumeSaved]. */
    val savedProduct: Product? = null,
)

/**
 * Edits one product (name, description, status, price, stock) or creates a new one through
 * [ir.shopmanager.data.woo.WooStoreWriter].
 *
 * The writer checks the expected value before writing and reads the value back afterwards, so this
 * ViewModel only reports success for a confirmed write. A precondition or read-back mismatch is an
 * error that shows the store's current value; it never claims that the change was applied.
 * Variation rows are written through their parent product path.
 */
class ProductEditViewModel(
    private val container: AppContainer,
    private val storeUrl: String,
    product: Product?,
) : ViewModel() {

    private val _ui = MutableStateFlow(
        ProductEditUi(
            product = product,
            isCreate = product == null,
            nameText = product?.name.orEmpty(),
            descriptionText = product?.description.orEmpty(),
            statusText = product?.status.orEmpty(),
            priceText = product?.price.orEmpty(),
            stockText = product?.stockQuantity?.toString().orEmpty(),
            manageStock = product?.manageStock ?: true,
        ),
    )
    val ui: StateFlow<ProductEditUi> = _ui.asStateFlow()

    fun onNameChange(value: String) {
        _ui.value = _ui.value.copy(nameText = value, result = null)
    }

    fun onDescriptionChange(value: String) {
        _ui.value = _ui.value.copy(descriptionText = value, result = null)
    }

    fun onStatusChange(value: String) {
        _ui.value = _ui.value.copy(statusText = value, result = null)
    }

    fun onPriceChange(value: String) {
        _ui.value = _ui.value.copy(priceText = value, result = null)
    }

    fun onStockChange(value: String) {
        _ui.value = _ui.value.copy(stockText = value, result = null)
    }

    fun onManageStockChange(value: Boolean) {
        _ui.value = _ui.value.copy(manageStock = value, result = null)
    }

    fun consumeSaved() {
        _ui.value = _ui.value.copy(savedProduct = null)
    }

    /** Validates [newPrice], then writes it guarded by the price currently shown for the product. */
    fun savePrice(newPrice: String) {
        val ui = _ui.value
        if (ui.saving) return
        val product = ui.product ?: return
        val normalized = normalizePrice(newPrice)
        if (normalized == null) {
            _ui.value = ui.copy(result = EditResult("قیمت معتبر نیست؛ یک عدد وارد کن (مثلاً ۱۲۵۰۰۰).", false))
            return
        }
        val writer = container.wooWriter(storeUrl)
        if (writer == null) {
            _ui.value = ui.copy(result = EditResult(STORE_NOT_CONFIGURED, false))
            return
        }
        val (productId, variationId) = product.writeTarget()
        viewModelScope.launch {
            _ui.value = _ui.value.copy(saving = true, result = null, savedProduct = null)
            when (
                val outcome = writer.updateProductPrice(
                    productId = productId,
                    variationId = variationId,
                    expectedPrice = product.price,
                    newPrice = normalized,
                )
            ) {
                is Outcome.Ok -> applyPriceResult(outcome.value, normalized)
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    saving = false,
                    result = EditResult(outcome.error.messageFa, false),
                )
            }
        }
    }

    /** Validates [newQuantity], then writes it guarded by the stock currently shown for the product. */
    fun saveStock(newQuantity: String) {
        val ui = _ui.value
        if (ui.saving) return
        val product = ui.product ?: return
        if (!product.manageStock) {
            _ui.value = ui.copy(
                result = EditResult("مدیریت موجودی برای این محصول فعال نیست؛ تغییر موجودی ممکن نیست.", false),
            )
            return
        }
        val quantity = normalizeStock(newQuantity)
        if (quantity == null) {
            _ui.value = ui.copy(result = EditResult("موجودی معتبر نیست؛ یک عدد صحیح وارد کن.", false))
            return
        }
        val writer = container.wooWriter(storeUrl)
        if (writer == null) {
            _ui.value = ui.copy(result = EditResult(STORE_NOT_CONFIGURED, false))
            return
        }
        val (productId, variationId) = product.writeTarget()
        viewModelScope.launch {
            _ui.value = _ui.value.copy(saving = true, result = null, savedProduct = null)
            when (
                val outcome = writer.updateStockQuantity(
                    productId = productId,
                    variationId = variationId,
                    expectedQuantity = product.stockQuantity,
                    newQuantity = quantity,
                )
            ) {
                is Outcome.Ok -> applyStockResult(outcome.value, quantity)
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    saving = false,
                    result = EditResult(outcome.error.messageFa, false),
                )
            }
        }
    }

    /**
     * Writes name, description and/or status guarded by the values the sheet showed.
     * A name/status only counts as a change when it differs from the product; an emptied
     * description is written as "" so the store clears it.
     */
    fun saveDetails(name: String?, description: String?, status: String?) {
        val ui = _ui.value
        if (ui.saving) return
        val product = ui.product
        if (product == null) {
            _ui.value = ui.copy(result = EditResult(CREATE_ONLY, false))
            return
        }
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() && it != product.name.trim() }
        val cleanStatus = status?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != product.status.trim().lowercase() }
        val cleanDescription = description?.takeIf { it != product.description }
        if (cleanName == null && cleanStatus == null && cleanDescription == null) {
            _ui.value = ui.copy(result = EditResult("مقداری برای تغییر نیست.", false))
            return
        }
        if (cleanStatus != null && !ProductStatus.isAllowed(cleanStatus)) {
            _ui.value = ui.copy(result = EditResult(STATUS_INVALID, false))
            return
        }
        val writer = container.wooWriter(storeUrl)
        if (writer == null) {
            _ui.value = ui.copy(result = EditResult(STORE_NOT_CONFIGURED, false))
            return
        }
        viewModelScope.launch {
            _ui.value = _ui.value.copy(saving = true, result = null, savedProduct = null)
            when (
                val outcome = writer.updateProductDetails(
                    productId = product.id,
                    expectedName = cleanName?.let { product.name },
                    expectedDescription = cleanDescription?.let { product.description },
                    expectedStatus = cleanStatus?.let { product.status },
                    name = cleanName,
                    description = cleanDescription,
                    status = cleanStatus,
                )
            ) {
                is Outcome.Ok -> applyDetailsResult(outcome.value, cleanName, cleanDescription, cleanStatus)
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    saving = false,
                    result = EditResult(outcome.error.messageFa, false),
                )
            }
        }
    }

    /** Creates a new product; success is only reported after the store's read-back. */
    fun createProduct() {
        val ui = _ui.value
        if (ui.saving) return
        val name = ui.nameText.trim()
        if (name.isEmpty()) {
            _ui.value = ui.copy(result = EditResult("نام محصول لازم است.", false))
            return
        }
        val price = normalizePrice(ui.priceText)
        if (price == null) {
            _ui.value = ui.copy(result = EditResult("قیمت معتبر نیست؛ یک عدد وارد کن (مثلاً ۱۲۵۰۰۰).", false))
            return
        }
        val stock = ui.stockText.trim()
        val quantity = if (stock.isEmpty()) null else normalizeStock(stock)
        if (stock.isNotEmpty() && quantity == null) {
            _ui.value = ui.copy(result = EditResult("موجودی معتبر نیست؛ یک عدد صحیح وارد کن.", false))
            return
        }
        val status = ui.statusText.trim().lowercase().ifEmpty { ProductStatus.DRAFT }
        if (!ProductStatus.isAllowed(status)) {
            _ui.value = ui.copy(result = EditResult(STATUS_INVALID, false))
            return
        }
        val writer = container.wooWriter(storeUrl)
        if (writer == null) {
            _ui.value = ui.copy(result = EditResult(STORE_NOT_CONFIGURED, false))
            return
        }
        viewModelScope.launch {
            _ui.value = _ui.value.copy(saving = true, result = null, savedProduct = null)
            when (
                val outcome = writer.createProduct(
                    name = name,
                    description = ui.descriptionText,
                    price = price,
                    regularPrice = price,
                    stockQuantity = quantity,
                    manageStock = ui.manageStock && quantity != null,
                    status = status,
                )
            ) {
                is Outcome.Ok -> {
                    val created = outcome.value
                    _ui.value = _ui.value.copy(
                        saving = false,
                        product = created,
                        isCreate = false,
                        nameText = created.name,
                        descriptionText = created.description,
                        statusText = created.status,
                        priceText = created.price,
                        stockText = created.stockQuantity?.toString().orEmpty(),
                        manageStock = created.manageStock,
                        savedProduct = created,
                        result = EditResult("محصول ساخته شد: ${created.name} (#${created.id})", true),
                    )
                }
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    saving = false,
                    result = EditResult(outcome.error.messageFa, false),
                )
            }
        }
    }

    private fun applyDetailsResult(
        check: WriteCheck,
        name: String?,
        description: String?,
        status: String?,
    ) {
        val product = _ui.value.product ?: return
        if (check.confirmed) {
            val updated = product.copy(
                name = name ?: product.name,
                description = description ?: product.description,
                status = status ?: product.status,
            )
            _ui.value = _ui.value.copy(
                saving = false,
                product = updated,
                nameText = updated.name,
                descriptionText = updated.description,
                statusText = updated.status,
                savedProduct = updated,
                result = EditResult(
                    "جزئیات محصول با موفقیت ذخیره شد: ${updated.name} · وضعیت: ${ProductStatus.labelFa(updated.status)}",
                    true,
                ),
            )
        } else {
            _ui.value = _ui.value.copy(
                saving = false,
                result = mismatchResult(check, listOfNotNull(name, description, status).joinToString("، ")),
            )
        }
    }

    private fun applyPriceResult(check: WriteCheck, requested: String) {
        if (check.confirmed) {
            val confirmed = check.currentValue ?: requested
            // The write targets regular_price and only succeeds when it matched the shown price,
            // so both fields can move to the confirmed value.
            val updated = _ui.value.product?.copy(price = confirmed, regularPrice = confirmed) ?: return
            _ui.value = _ui.value.copy(
                saving = false,
                product = updated,
                priceText = confirmed,
                savedProduct = updated,
                result = EditResult("قیمت با موفقیت ذخیره شد: ${faNumber(confirmed)}", true),
            )
        } else {
            _ui.value = _ui.value.copy(
                saving = false,
                result = mismatchResult(check, _ui.value.product?.price),
            )
        }
    }

    private fun applyStockResult(check: WriteCheck, requested: Int) {
        if (check.confirmed) {
            val confirmed = check.currentValue?.toIntOrNull() ?: requested
            val product = _ui.value.product ?: return
            val updated = product.copy(
                stockQuantity = confirmed,
                stockStatus = when {
                    confirmed <= 0 -> StockStatus.OutOfStock
                    product.stockStatus == StockStatus.OutOfStock -> StockStatus.InStock
                    // Backorder status is a store-side setting; a positive quantity does not override it.
                    else -> product.stockStatus
                },
            )
            _ui.value = _ui.value.copy(
                saving = false,
                product = updated,
                stockText = confirmed.toString(),
                savedProduct = updated,
                result = EditResult("موجودی با موفقیت ذخیره شد: ${confirmed.toPersianDigits()}", true),
            )
            recordStockWrite(product, check, confirmed)
        } else {
            _ui.value = _ui.value.copy(
                saving = false,
                result = mismatchResult(check, _ui.value.product?.stockQuantity?.toString()),
            )
        }
    }

    /**
     * Appends the confirmed stock write to the local ledger. Runs after the UI is already
     * updated; a ledger failure is logged, never reported as a failed store write.
     */
    private fun recordStockWrite(product: Product, check: WriteCheck, after: Int) {
        val (productId, variationId) = product.writeTarget()
        val before = check.previousValue?.toIntOrNull()
        viewModelScope.launch {
            val outcome = container.inventoryLedger.recordStockWrite(
                productId = productId,
                variationId = variationId,
                sku = product.sku,
                before = before,
                after = after,
                type = InventoryEntryType.ADJUSTMENT,
                source = InventorySource.MANUAL,
                actor = "user",
            )
            if (outcome is ir.shopmanager.data.local.LedgerOutcome.Failed) {
                container.logger.w("Inventory", "stock write of product $productId not recorded: ${outcome.messageFa}")
            }
        }
    }

    /** A mismatch is reported with the store's current value and the value the write was based on. */
    private fun mismatchResult(check: WriteCheck, fallbackExpected: String?): EditResult {
        val current = check.currentValue ?: "نامعلوم"
        val expected = check.previousValue ?: fallbackExpected ?: "نامعلوم"
        return EditResult(
            "تغییر اعمال نشد. مقدار فعلی فروشگاه: ${faNumber(current)} · مقدار مورد انتظار: ${faNumber(expected)}. هیچ تغییری تأیید نشد.",
            false,
        )
    }

    /** WooCommerce writes a variation through its parent: /products/{parent}/variations/{id}. */
    private fun Product.writeTarget(): Pair<Long, Long?> {
        val parent = parentId
        return if (isVariation && parent != null) parent to id else id to null
    }

    companion object {
        private const val STORE_NOT_CONFIGURED =
            "فروشگاه تنظیم نشده است؛ ابتدا در تنظیمات آدرس فروشگاه و کلیدهای ووکامرس را وارد کن."
        private const val STATUS_INVALID = "وضعیت مجاز نیست؛ فقط draft یا publish."
        private const val CREATE_ONLY = "ساخت محصول از این بخش انجام نمی‌شود."

        private val PRICE_PATTERN = Regex("""^\d{1,15}(\.\d{1,2})?$""")
        private val STOCK_PATTERN = Regex("""^-?\d{1,10}$""")

        private fun normalizePrice(raw: String): String? {
            val text = raw.toAsciiDigits().trim().replace(",", "").replace("،", "").replace("٬", "")
            return text.takeIf { PRICE_PATTERN.matches(it) }
        }

        private fun normalizeStock(raw: String): Int? {
            val text = raw.toAsciiDigits().trim().replace(",", "").replace("،", "").replace("٬", "")
            if (!STOCK_PATTERN.matches(text)) return null
            return text.toIntOrNull()
        }

        /** Persian/Arabic digits and decimal separators to ASCII; everything else is kept. */
        private fun String.toAsciiDigits(): String = map { c ->
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                '٫' -> '.'
                else -> c
            }
        }.joinToString("")
    }
}

/** Persian display for a numeric string; non-numeric text is returned unchanged. */
internal fun faNumber(raw: String?): String {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return "نامعلوم"
    val whole = text.substringBefore('.').toLongOrNull() ?: return text
    return whole.toPersianDigits()
}
