package com.nltv.chafenqi

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nltv.chafenqi.ui.theme.ChafenqiTheme
import com.nltv.chafenqi.view.login.LoginField
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import me.zhanghai.compose.preference.defaultPreferenceFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LoginResourceIdTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loginAndRegistrationExposeResourceIdsToAndroid() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val originalFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }

        try {
            composeRule.setContent {
                val userState = remember { CFQUserStateViewModel() }
                CompositionLocalProvider(LocalUserState provides userState) {
                    ChafenqiTheme {
                        ProvidePreferenceLocals(flow = defaultPreferenceFlow()) {
                            LoginField(remember { SnackbarHostState() })
                        }
                    }
                }
            }

            composeRule.waitUntil(5_000) {
                val root = automation.rootInActiveWindow
                root.findByResourceId("login.username")?.isEditable == true &&
                    root.findByResourceId("login.password")?.isEditable == true &&
                    root.findByResourceId("login.submit")?.isClickable == true
            }

            composeRule.onNodeWithText("新用户注册").performClick()

            composeRule.waitUntil(5_000) {
                val root = automation.rootInActiveWindow
                root.findByResourceId("register.submit")?.isClickable == true &&
                    root.findByResourceId("login.submit") == null
            }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    private fun AccessibilityNodeInfo?.findByResourceId(id: String): AccessibilityNodeInfo? {
        val node = this ?: return null
        if (node.viewIdResourceName == id) return node

        for (index in 0 until node.childCount) {
            val match = node.getChild(index).findByResourceId(id)
            if (match != null) return match
        }
        return null
    }
}
