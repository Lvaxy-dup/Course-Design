package com.dshaness.coursetable.charging

/** 课程演示点位。设备编号为合成数据，仅用于状态解析及展示。 */
object ChargingCatalog {
    val locations: List<ChargingLocation> = listOf(
        // —— 徐海学院 ——
        ChargingLocation(
            id = "xh-xue1", name = "学1前", area = "徐海学院",
            devices = listOf(
                ChargingDevice(suid = "880000000000001", deviceId = "980001", portCount = 12, providerName = "学1前"),
            ),
        ),
        ChargingLocation(
            id = "xh-xue3", name = "学3前", area = "徐海学院",
            devices = listOf(
                ChargingDevice(suid = "880000000000002", deviceId = "980002", portCount = 12, providerName = "学3前"),
            ),
        ),
        ChargingLocation(
            id = "xh-xue7-west", name = "学7西侧", area = "徐海学院",
            devices = listOf(
                ChargingDevice(suid = "880000000000003", deviceId = "980003", portCount = 12, providerName = "学7西侧"),
                ChargingDevice(suid = "880000000000004", deviceId = "980004", portCount = 12, providerName = "学7西侧"),
            ),
        ),
        ChargingLocation(
            id = "xh-xue21", name = "学21", area = "徐海学院",
            devices = listOf(
                ChargingDevice(suid = "880000000000005", deviceId = "980005", portCount = 12, providerName = "学21"),
            ),
        ),
        ChargingLocation(
            id = "xh-jiao5-east", name = "教5东侧", area = "徐海学院",
            devices = listOf(
                ChargingDevice(suid = "880000000000006", deviceId = "980006", portCount = 12, providerName = "教5东侧"),
                ChargingDevice(suid = "880000000000007", deviceId = "980007", portCount = 12, providerName = "教5东侧"),
                ChargingDevice(suid = "880000000000008", deviceId = "980008", portCount = 12, providerName = "教5东侧"),
            ),
        ),
        ChargingLocation(
            id = "xh-basketball", name = "文昌篮球场", area = "徐海学院",
            devices = listOf(
                ChargingDevice(suid = "880000000000009", deviceId = "980009", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000010", deviceId = "980010", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000011", deviceId = "980011", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000012", deviceId = "980012", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000013", deviceId = "980013", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000014", deviceId = "980014", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000015", deviceId = "980015", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000016", deviceId = "980016", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000017", deviceId = "980017", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000018", deviceId = "980018", portCount = 12, providerName = "文昌篮球场"),
                ChargingDevice(suid = "880000000000019", deviceId = "980019", portCount = 12, providerName = "文昌篮球场"),
            ),
        ),
        ChargingLocation(
            id = "xh-north-plaza", name = "徐海学院北广场", area = "徐海学院",
            devices = listOf(
                ChargingDevice(suid = "880000000000020", deviceId = "980020", portCount = 12, providerName = "徐海学院北广场"),
            ),
        ),
        // —— 中国矿业大学 ——
        ChargingLocation(
            id = "cumt-xue10", name = "学10", area = "中国矿业大学",
            devices = listOf(
                ChargingDevice(suid = "880000000000021", deviceId = "980021", portCount = 12, providerName = "学10"),
            ),
        ),
        ChargingLocation(
            id = "cumt-xue11", name = "学11", area = "中国矿业大学",
            devices = listOf(
                ChargingDevice(suid = "880000000000022", deviceId = "980022", portCount = 12, providerName = "学11"),
            ),
        ),
        ChargingLocation(
            id = "cumt-jiao4-south", name = "教4南", area = "中国矿业大学",
            devices = listOf(
                ChargingDevice(suid = "880000000000023", deviceId = "980023", portCount = 12, providerName = "教4南"),
                ChargingDevice(suid = "880000000000024", deviceId = "980024", portCount = 12, providerName = "教4南"),
                ChargingDevice(suid = "880000000000025", deviceId = "980025", portCount = 12, providerName = "教4南"),
                ChargingDevice(suid = "880000000000026", deviceId = "980026", portCount = 12, providerName = "教4南"),
            ),
        ),
        ChargingLocation(
            id = "cumt-dan3-shed", name = "单3车棚", area = "中国矿业大学",
            devices = listOf(
                ChargingDevice(suid = "880000000000027", deviceId = "980027", portCount = 12, providerName = "单3车棚"),
            ),
        ),
        // —— 文昌家属区 ——
        ChargingLocation(
            id = "wc-dong2", name = "东2楼", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000028", deviceId = "980028", portCount = 12, providerName = "东2楼"),
            ),
        ),
        ChargingLocation(
            id = "wc-dong31", name = "东31", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000029", deviceId = "980029", portCount = 12, providerName = "东31"),
            ),
        ),
        ChargingLocation(
            id = "wc-xi3", name = "西3", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000030", deviceId = "980030", portCount = 12, providerName = "西3"),
            ),
        ),
        ChargingLocation(
            id = "wc-xi7", name = "西7楼东北侧", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000031", deviceId = "980031", portCount = 12, providerName = "西7楼东北侧"),
            ),
        ),
        ChargingLocation(
            id = "wc-xi9", name = "西9", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000032", deviceId = "980032", portCount = 12, providerName = "西9"),
            ),
        ),
        ChargingLocation(
            id = "wc-xi11", name = "西11", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000033", deviceId = "980033", portCount = 12, providerName = "西11"),
            ),
        ),
        ChargingLocation(
            id = "wc-xi19", name = "西19", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000034", deviceId = "980034", portCount = 12, providerName = "西19"),
            ),
        ),
        ChargingLocation(
            id = "wc-xi20", name = "西20", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000035", deviceId = "980035", portCount = 12, providerName = "西20"),
            ),
        ),
        ChargingLocation(
            id = "wc-g7", name = "G7楼", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000036", deviceId = "980036", portCount = 12, providerName = "G7楼"),
            ),
        ),
        ChargingLocation(
            id = "wc-g8", name = "G8楼", area = "文昌家属区",
            devices = listOf(
                ChargingDevice(suid = "880000000000037", deviceId = "980037", portCount = 12, providerName = "G8楼"),
            ),
        ),
    )
}
