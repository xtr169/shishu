package cn.shishu.core

import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()
