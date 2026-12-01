plugins {
    id("com.android.asset-pack")
}

assetPack {
    packName.set("models_pack")
    dynamicDelivery {
        deliveryType.set("install-time")
    }
}
