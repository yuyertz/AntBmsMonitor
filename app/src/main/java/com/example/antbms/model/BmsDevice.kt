package com.example.antbms.model

data class BmsDevice(
    val name: String,
    val address: String,
    val rssi: Int,
    val isBle: Boolean = true
)
