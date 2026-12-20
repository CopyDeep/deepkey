package com.copydeep.deepkey.packs.zhqwerty

import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.ime.chinese.BaseChineseInputDriver
import com.copydeep.deepkey.ime.chinese.ChineseDriverHost

/**
 * Input driver for [ZhQwertyPack]: delegates shared Chinese composing, accent
 * commits, Return 确认, offline predictions, and kaomoji handling to
 * [BaseChineseInputDriver].
 */
class ZhQwertyInputDriver(
    host: Host,
) : BaseChineseInputDriver(host) {

    interface Host : ChineseDriverHost

    override val packId: KeyboardPackId = KeyboardPackId.ZH_QWERTY
}
