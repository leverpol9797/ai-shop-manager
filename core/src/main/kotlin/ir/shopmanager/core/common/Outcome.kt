package ir.shopmanager.core.common

/** Result wrapper for domain operations: no exceptions cross the domain boundary. */
sealed interface Outcome<out T> {
    data class Ok<T>(val value: T) : Outcome<T>
    data class Err(val error: AppError) : Outcome<Nothing>
}

/** Typed, user-presentable errors. Messages are Persian because they reach the UI directly. */
sealed interface AppError {
    val messageFa: String

    data class Network(override val messageFa: String = "اتصال به شبکه برقرار نشد.") : AppError
    data class Timeout(override val messageFa: String = "درخواست بیش از حد طول کشید.") : AppError
    data class Unauthorized(override val messageFa: String = "کلید یا مجوز فروشگاه نامعتبر است.") : AppError
    data class Forbidden(override val messageFa: String = "دسترسی به این بخش مجاز نیست.") : AppError
    data class NotFound(override val messageFa: String = "موردی پیدا نشد.") : AppError
    data class RateLimited(override val messageFa: String = "تعداد درخواست‌ها زیاد است؛ کمی بعد دوباره امتحان کن.") : AppError
    data class Server(val status: Int, override val messageFa: String = "خطای سرور فروشگاه ($status).") : AppError
    data class InvalidUrl(override val messageFa: String = "آدرس فروشگاه معتبر نیست. آدرس کامل با https لازم است.") : AppError
    data class Parse(override val messageFa: String = "پاسخ فروشگاه قابل خواندن نبود.") : AppError
    data class Unknown(override val messageFa: String = "خطای ناشناخته رخ داد.") : AppError
}

fun Throwable.toAppError(): AppError = when (this) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.io.IOException -> AppError.Network()
    is java.net.SocketTimeoutException -> AppError.Timeout()
    is kotlinx.serialization.SerializationException -> AppError.Parse()
    else -> AppError.Unknown()
}

inline fun <T, R> Outcome<T>.map(transform: (T) -> R): Outcome<R> = when (this) {
    is Outcome.Ok -> Outcome.Ok(transform(value))
    is Outcome.Err -> this
}
