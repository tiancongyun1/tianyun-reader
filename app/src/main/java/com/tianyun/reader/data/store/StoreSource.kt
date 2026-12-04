package com.tianyun.reader.data.store

/** 书源统一接口：搜索返回书目，下载返回字节（由下载器校验后入书架） */
interface StoreSource {
    val config: BookSource

    /** 搜索；comic=true 时只返回漫画类书目 */
    fun search(query: String, comic: Boolean): List<StoreBook>

    /** 下载某本书的字节流 */
    fun download(book: StoreBook): ByteArray
}
