package com.coc.suncode.jar.code.colorschema

/** Additional 1280x720 controls observed on CN 19.100.1. Keep the older layouts available. */
object VillageControls {
    val battleEntry = ColorSchema.parse(
        23, 582, 44, 604, "0ECCFA",
        "10|0|0ECCFA,45|0|34D4FB,90|0|0ECCFA,0|28|10C7FD,0|82|0FB9FC,90|82|15BFFF,100|25|567A9F,40|39|101010,63|23|3AB3F8,55|53|666166,75|40|1B6BD3,27|36|D3EFFD", 0, 0.88
    )
    val editArmy = ColorSchema.parse(
        72, 648, 94, 666, "8EEABF",
        "12|0|8EEABF,53|0|8EEABF,73|0|8EEABF,0|34|3AD48B,40|34|3AD48B,73|34|3AD48B,-51|1|91EBC2,-45|19|56F1FF,-35|25|7D7DDD,-54|24|3AD48B", 0, 0.88
    )
    val profileTabs = ColorSchema.parse(
        151, 29, 170, 42, "E0E8E8",
        "22|0|E0E8E8,100|0|E0E8E8,80|50|E0E8E8,87|36|E0E8E8,120|12|E0E8E8,150|3|657179,265|3|657179,495|3|657179,857|3|657179,950|2|D7D5F5,580|55|657179", 0, 0.92
    )
    val moreSettings = ColorSchema.parse(
        448, 615, 460, 628, "85F6DD",
        "20|0|85F6DD,60|0|85F6DD,120|0|85F6DD,145|0|85F6DD,0|24|2DC67D,26|24|2DC67D,120|24|2DC67D,145|24|2DC67D,1|-16|E0E8E8,120|-16|E0E8E8,70|-444|1511DC", 0, 0.9
    )
    // The background alone is insufficient: verify the retry label before touching a system dialog.
    val darkDialog = ColorSchema.parse(
        269, 243, 272, 247, "201B1A",
        "50|0|201B1A,200|0|201B1A,580|0|201B1A,710|0|201B1A,0|140|201B1A,150|180|201B1A,280|180|201B1A,600|180|201B1A,700|170|201B1A,230|250|201B1A", 0, 0.99
    )
}
