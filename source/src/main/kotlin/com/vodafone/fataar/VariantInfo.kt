package com.vodafone.fataar

import com.android.build.api.variant.LibraryVariant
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
            // isMinifyEnabled is declared on CanMinifyCode (extended by LibraryVariant) with an
            // identical `boolean isMinifyEnabled()` signature across AGP 8.0-9.0. fat-aar only
            // applies to library modules, so the variant is always a LibraryVariant.
            val minifyEnabled = (variant as? LibraryVariant)?.isMinifyEnabled ?: false
            return VariantInfo(
                name = variant.name,
                buildTypeName = variant.buildType,
                flavorName = variant.flavorName,
                minifyEnabled = minifyEnabled
            )
        }
    }
}

