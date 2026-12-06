import org.gradle.api.Project

/**
 * Si el build incluye los targets de iOS, según la propiedad `kore.ios`: `true` (o sin definir) los incluye y
 * `false` los quita. Cualquier otro valor falla al configurar, para que un `kore.ios=ture` o un `-Pkore.ios=1` no
 * apaguen iOS en silencio. La leen igual [KmpLibraryConventionPlugin], que decide los targets, y
 * [PublishConventionPlugin], que no publica en GitHub Packages sin iOS.
 */
internal fun Project.koreIosEnabled(): Boolean =
    when (val valor = providers.gradleProperty("kore.ios").orNull?.trim()) {
        null, "true" -> true
        "false" -> false
        else -> error("kore.ios debe ser true o false, no '$valor'")
    }
