package com.phoneuse.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxDeleteConfirmationTest {
    @Test fun downloadingAnApkDoesNotAskForDeleteConfirmation() {
        val command = """curl -sL -A "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36" "[https://apkpure.com/bilibili-tv-danmaku-bili/com](https://apkpure.com/bilibili-tv-danmaku-bili/com) .danmaku.bili" -o/tmp/apk"""
        assertFalse(TermuxShellModule.deletesData(command))
    }

    @Test fun quotedTextAndOutputRedirectionAreNotMistakenForDeletion() {
        assertFalse(TermuxShellModule.deletesData("printf '%s\\n' 'rm is just text' > /tmp/result.txt"))
        assertFalse(TermuxShellModule.deletesData("curl https://example.com/rm-notes -o /tmp/result.txt"))
        assertFalse(TermuxShellModule.deletesData("settings put system screen_brightness 80"))
    }

    @Test fun packageInstallAndRemovalCommandsAreDetectedForConfirmation() {
        assertTrue(TermuxShellModule.changesInstalledPackages("pm install /sdcard/Download/app.apk"))
        assertTrue(TermuxShellModule.changesInstalledPackages("cmd package install-existing com.example.app"))
        assertTrue(TermuxShellModule.changesInstalledPackages("pm uninstall com.example.app"))
        assertTrue(TermuxShellModule.changesInstalledPackages("cmd package uninstall com.example.app"))
        assertFalse(TermuxShellModule.changesInstalledPackages("echo 'pm install is an example'"))
        assertFalse(TermuxShellModule.changesInstalledPackages("curl https://example.com/install.apk"))
    }

    @Test fun actualDeleteCommandsStillRequireConfirmation() {
        assertTrue(TermuxShellModule.deletesData("rm /tmp/old.apk"))
        assertTrue(TermuxShellModule.deletesData("curl https://example.com/apk -o /tmp/apk && rm /tmp/old.apk"))
        assertTrue(TermuxShellModule.deletesData("bash -c 'rm /tmp/old.apk'"))
        assertTrue(TermuxShellModule.deletesData("find /tmp -name '*.apk' -delete"))
        assertTrue(TermuxShellModule.deletesData("git rm old.apk"))
        assertTrue(TermuxShellModule.deletesData("wipefs /dev/block/example"))
        assertTrue(TermuxShellModule.deletesData("dd if=/dev/zero of=/dev/block/example"))
    }
}
