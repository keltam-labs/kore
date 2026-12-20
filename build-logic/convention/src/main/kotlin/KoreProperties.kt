import org.gradle.api.Project

/**
 * Whether to include iOS targets. The `kore.ios` property defaults to `true`. Only `false` disables iOS. Reject
 * other values at configuration time so typos like `kore.ios=ture` or `-Pkore.ios=1` cannot silently disable
 * it. [KmpLibraryConventionPlugin] uses this setting to select targets and [PublishConventionPlugin] requires
 * iOS to publish to GitHub Packages.
 */
internal fun Project.koreIosEnabled(): Boolean = when (val value = findProperty("kore.ios")?.toString()?.trim()) {
    null, "true" -> true
    "false" -> false
    else -> error("kore.ios must be true or false, got '$value'")
}
