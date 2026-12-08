package app.tubehaus.patch







@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class Patchable

object NotPatched
