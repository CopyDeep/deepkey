package com.copydeep.deepkey.ime

import com.copydeep.deepkey.core.model.KeyboardPackRegistry
import com.copydeep.deepkey.keyboard.pack.HostKeyboardPack
import com.copydeep.deepkey.keyboard.pack.HostKeyboardPackRegistry
import com.copydeep.deepkey.packs.enqwerty.EnQwertyPack
import com.copydeep.deepkey.packs.zhqwerty.ZhQwertyPack
import com.copydeep.deepkey.packs.zht9.ZhT9Pack

/**
 * Single Composition Root and metadata SSOT registering all built-in
 * [HostKeyboardPack]s for `:app`. Adding a new keyboard pack requires adding
 * its Gradle module dependency, appending an entry to [all], and wiring its
 * [com.copydeep.deepkey.core.spi.PackInputDriver] into `ImeRuntime.driversByPackId`.
 */
object DefaultKeyboardPacks {

    val all: List<HostKeyboardPack> = listOf(
        EnQwertyPack,
        ZhQwertyPack,
        ZhT9Pack,
    )

    val coreRegistry: KeyboardPackRegistry = KeyboardPackRegistry(all.map { it.descriptor() })

    fun registry(): HostKeyboardPackRegistry = HostKeyboardPackRegistry(all)
}
