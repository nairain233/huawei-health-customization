import com.android.build.api.dsl.ApplicationExtension
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
}

extensions.configure<ApplicationExtension> {
    namespace = "love.nairain.huawei"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "love.nairain.huawei"
        minSdk = 28
        targetSdk = 37
        versionCode = 25
        versionName = "2.5"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
        }
    }
    packaging {
        dex {
            useLegacyPackaging = true
        }
    }
    compileOptions {
        // �������й��������ֽ���Ŀ�꣬���� UI Ǩ����������������
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    lint {
        // �������������Ҫ������֤������ΪԴ�������澯������
        disable += "AndroidGradlePluginVersion"
        // �̶���������������������֤��Զ�˷����°汾��Ӧʹ���й���ʧ�ܡ�
        disable += "GradleDependency"
        warningsAsErrors = true
    }

}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
    }
}

dependencies {
    implementation(libs.dexkit)
    implementation(libs.androidx.core.ktx)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.savedstate)
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    // ��ʽʹ�� Miuix ���еķ����¼�������������������ͨ Dialog��������·�ɿ�ܡ�
    implementation(libs.androidx.navigationevent)
    implementation(libs.androidx.navigationevent.compose)
    compileOnly(libs.libxposed.api)
    testImplementation(libs.junit)
    testImplementation(libs.libxposed.api)
    testImplementation(libs.json.test)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.compose.ui.test)
}

// ��ѡ����ʵ APK ��λ���ԣ����� native ������֤�����ṩ���������ģ�顣
tasks.withType<Test>().configureEach {
    listOf("scan.native", "scan.apk", "scan.resources", "scan.output", "scan.fixture", "scan.structure", "scan.version", "scan.hwt").forEach { key ->
        systemProperty(key, providers.gradleProperty(key).getOrElse(""))
    }
}
