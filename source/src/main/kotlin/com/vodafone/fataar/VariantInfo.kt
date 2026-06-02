package com.vodafone.fataar

import com.android.build.api.variant.Variant

data class VariantInfo(
    val name: String,
    val buildTypeName: String?,
    val flavorName: String?,
    val minifyEnabled: Boolean
) {
    companion object {
        @JvmStatic
        fun fromNew(variant: Variant): VariantInfo {
            val minifyEnabled = try {
                // AGP 9.0+ uses property, older versions use method
                val method = variant.javaClass.getMethod("isMinifyEnabled")
                method.invoke(variant) as Boolean
            } catch (_: Exception) {
                false
            }
            return VariantInfo(
                name = variant.name,
                buildTypeName = variant.buildType,
                flavorName = variant.flavorName,
                minifyEnabled = minifyEnabled
            )
        }
    }
}

