package dev.appharbor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimizationLogicTest {

    private fun app(
        packageName: String,
        sourceApk: String?,
        splitApks: List<String> = emptyList()
    ) = AppSummary(
        packageName = packageName,
        label = packageName,
        versionName = "1.0",
        versionCode = 1L,
        system = false,
        enabled = true,
        firstInstallTime = 0L,
        lastUpdateTime = 0L,
        sourceApk = sourceApk,
        splitApks = splitApks
    )

    @Test
    fun exportPlanSkipsPackageWithMissingBase() {
        val plan = ExportPlanner.plan(
            listOf(
                app(
                    "com.example.app",
                    sourceApk = "/data/app/base.apk",
                    splitApks = listOf("/data/app/split_config.en.apk")
                )
            )
        ) { path -> path.endsWith("split_config.en.apk") }

        assertEquals(0, plan.exportedPackages)
        assertEquals(listOf("com.example.app"), plan.skippedPackages)
        assertTrue(plan.entries.isEmpty())
    }

    @Test
    fun exportPlanSkipsPackageWithMissingSplit() {
        val plan = ExportPlanner.plan(
            listOf(
                app(
                    "com.example.app",
                    sourceApk = "/data/app/base.apk",
                    splitApks = listOf(
                        "/data/app/split_config.en.apk",
                        "/data/app/split_config.arm64_v8a.apk"
                    )
                )
            )
        ) { path -> !path.endsWith("arm64_v8a.apk") }

        assertEquals(0, plan.exportedPackages)
        assertEquals(listOf("com.example.app"), plan.skippedPackages)
        assertTrue(plan.entries.isEmpty())
    }

    @Test
    fun exportPlanNamesBaseAndSplitsAndDedupesPackages() {
        val complete = app(
            "com.example.app",
            sourceApk = "/data/app/base.apk",
            splitApks = listOf("/data/app/split_config.en.apk")
        )
        val plan = ExportPlanner.plan(listOf(complete, complete)) { true }

        assertEquals(1, plan.exportedPackages)
        assertEquals(
            listOf(
                "com.example.app.apk",
                "com.example.app-split_config.en.apk"
            ),
            plan.entries.map { it.entryName }
        )
    }

    @Test
    fun rootScriptTargetsUserZeroForEnableAndClear() {
        val enable = RootController.buildScript(
            RootAction.ENABLE,
            listOf("com.example.app")
        )
        val clear = RootController.buildScript(
            RootAction.CLEAR_DATA,
            listOf("com.example.app")
        )

        assertTrue(enable.contains("pm enable --user 0 com.example.app"))
        assertTrue(clear.contains("pm clear --user 0 com.example.app"))
    }

    @Test
    fun rootParseTreatsFailureTextAsFailureDespiteZeroExit() {
        val output = """
            Failure [DELETE_FAILED_INTERNAL_ERROR]
            @@APPHARBOR@@ com.example.app 0
            Success
            @@APPHARBOR@@ com.example.other 0
        """.trimIndent()

        val parsed = RootController.parseOutput(
            output,
            listOf("com.example.app", "com.example.other"),
            RootAction.UNINSTALL
        )

        assertEquals(listOf("com.example.app"), parsed.failedPackages)
    }

    @Test
    fun rootParseTreatsMissingMarkerAsFailure() {
        val parsed = RootController.parseOutput(
            "su: permission denied",
            listOf("com.example.app"),
            RootAction.DISABLE
        )

        assertEquals(listOf("com.example.app"), parsed.failedPackages)
    }

    @Test
    fun rootParseTreatsFailedAndWrongEndStateAsFailure() {
        val clear = RootController.parseOutput(
            "Failed\n@@APPHARBOR@@ com.example.app 0",
            listOf("com.example.app"),
            RootAction.CLEAR_DATA
        )
        val enable = RootController.parseOutput(
            "Package com.example.app new state: disabled-user\n" +
                "@@APPHARBOR@@ com.example.app 0",
            listOf("com.example.app"),
            RootAction.ENABLE
        )
        val disable = RootController.parseOutput(
            "Package com.example.app new state: enabled\n" +
                "@@APPHARBOR@@ com.example.app 0",
            listOf("com.example.app"),
            RootAction.DISABLE
        )

        assertEquals(listOf("com.example.app"), clear.failedPackages)
        assertEquals(listOf("com.example.app"), enable.failedPackages)
        assertEquals(listOf("com.example.app"), disable.failedPackages)
    }

    @Test
    fun rootParseIgnoresExceptionSegmentInPackageName() {
        val enable = RootController.parseOutput(
            "Package com.exception.app new state: enabled\n" +
                "@@APPHARBOR@@ com.exception.app 0",
            listOf("com.exception.app"),
            RootAction.ENABLE
        )
        val failure = RootController.parseOutput(
            "Exception occurred while executing 'enable':\n" +
                "@@APPHARBOR@@ com.example.app 0",
            listOf("com.example.app"),
            RootAction.ENABLE
        )

        assertEquals(emptyList<String>(), enable.failedPackages)
        assertEquals(listOf("com.example.app"), failure.failedPackages)
    }

    @Test
    fun rootGuardBlocksCriticalAndOwnPackagesExceptEnable() {
        val packages = listOf(
            "android",
            "com.android.systemui",
            "dev.appharbor.mobile",
            "com.example.app"
        )

        assertEquals(
            listOf("android", "com.android.systemui", "dev.appharbor.mobile"),
            RootController.blockedPackages(
                RootAction.UNINSTALL,
                packages,
                ownPackage = "dev.appharbor.mobile"
            )
        )
        assertTrue(
            RootController.blockedPackages(
                RootAction.ENABLE,
                packages,
                ownPackage = "dev.appharbor.mobile"
            ).isEmpty()
        )
    }
}
