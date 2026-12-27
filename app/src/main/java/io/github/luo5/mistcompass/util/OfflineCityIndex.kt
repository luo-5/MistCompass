// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.text.Normalizer
import java.util.Locale

/** Approximate WGS-84 map centers, rounded to hundredths of a degree. */
object OfflineCityIndex {
    data class City(val zh: String, val en: String, val lat: Double, val lng: Double)

    private val separators = Regex("""[^\p{L}\p{N}]+""")

    private fun key(value: String): String =
        Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            .replace(separators, "")

    private val cities = listOf(
        City("北京", "Beijing", 39.90, 116.40),
        City("上海", "Shanghai", 31.23, 121.47),
        City("广州", "Guangzhou", 23.13, 113.26),
        City("深圳", "Shenzhen", 22.54, 114.06),
        City("天津", "Tianjin", 39.13, 117.20),
        City("重庆", "Chongqing", 29.56, 106.55),
        City("成都", "Chengdu", 30.66, 104.07),
        City("杭州", "Hangzhou", 30.27, 120.15),
        City("武汉", "Wuhan", 30.59, 114.30),
        City("南京", "Nanjing", 32.06, 118.80),
        City("西安", "Xi'an", 34.26, 108.94),
        City("长沙", "Changsha", 28.23, 112.94),
        City("郑州", "Zhengzhou", 34.75, 113.63),
        City("石家庄", "Shijiazhuang", 38.04, 114.51),
        City("济南", "Jinan", 36.65, 117.12),
        City("太原", "Taiyuan", 37.87, 112.55),
        City("合肥", "Hefei", 31.82, 117.23),
        City("南昌", "Nanchang", 28.68, 115.86),
        City("福州", "Fuzhou", 26.08, 119.30),
        City("海口", "Haikou", 20.04, 110.32),
        City("昆明", "Kunming", 25.04, 102.71),
        City("贵阳", "Guiyang", 26.65, 106.63),
        City("南宁", "Nanning", 22.82, 108.37),
        City("沈阳", "Shenyang", 41.80, 123.43),
        City("长春", "Changchun", 43.88, 125.32),
        City("哈尔滨", "Harbin", 45.75, 126.63),
        City("呼和浩特", "Hohhot", 40.84, 111.75),
        City("兰州", "Lanzhou", 36.06, 103.83),
        City("西宁", "Xining", 36.62, 101.78),
        City("银川", "Yinchuan", 38.49, 106.23),
        City("乌鲁木齐", "Urumqi", 43.83, 87.62),
        City("拉萨", "Lhasa", 29.65, 91.13),
        City("香港", "Hong Kong", 22.28, 114.16),
        City("澳门", "Macau", 22.20, 113.54),
        City("台北", "Taipei", 25.03, 121.56),
        City("高雄", "Kaohsiung", 22.63, 120.30),
        City("青岛", "Qingdao", 36.07, 120.38),
        City("大连", "Dalian", 38.91, 121.61),
        City("宁波", "Ningbo", 29.87, 121.55),
        City("温州", "Wenzhou", 28.00, 120.70),
        City("苏州", "Suzhou", 31.30, 120.59),
        City("无锡", "Wuxi", 31.57, 120.30),
        City("厦门", "Xiamen", 24.48, 118.09),
        City("珠海", "Zhuhai", 22.27, 113.58),
        City("东莞", "Dongguan", 23.02, 113.75),
        City("佛山", "Foshan", 23.02, 113.12),
        City("桂林", "Guilin", 25.27, 110.29),
        City("三亚", "Sanya", 18.25, 109.51),
        City("洛阳", "Luoyang", 34.62, 112.45),
        City("徐州", "Xuzhou", 34.26, 117.19),

        City("东京", "Tokyo", 35.68, 139.69),
        City("大阪", "Osaka", 34.69, 135.50),
        City("京都", "Kyoto", 35.01, 135.77),
        City("首尔", "Seoul", 37.57, 126.98),
        City("釜山", "Busan", 35.18, 129.08),
        City("新加坡", "Singapore", 1.29, 103.85),
        City("曼谷", "Bangkok", 13.76, 100.50),
        City("吉隆坡", "Kuala Lumpur", 3.14, 101.69),
        City("雅加达", "Jakarta", -6.21, 106.85),
        City("马尼拉", "Manila", 14.60, 120.98),
        City("河内", "Hanoi", 21.03, 105.85),
        City("胡志明市", "Ho Chi Minh City", 10.78, 106.70),
        City("新德里", "New Delhi", 28.61, 77.21),
        City("孟买", "Mumbai", 19.08, 72.88),
        City("迪拜", "Dubai", 25.20, 55.27),
        City("伊斯坦布尔", "Istanbul", 41.01, 28.98),
        City("莫斯科", "Moscow", 55.75, 37.62),
        City("伦敦", "London", 51.51, -0.13),
        City("巴黎", "Paris", 48.86, 2.35),
        City("柏林", "Berlin", 52.52, 13.41),
        City("法兰克福", "Frankfurt", 50.11, 8.68),
        City("慕尼黑", "Munich", 48.14, 11.58),
        City("阿姆斯特丹", "Amsterdam", 52.37, 4.90),
        City("布鲁塞尔", "Brussels", 50.85, 4.35),
        City("马德里", "Madrid", 40.42, -3.70),
        City("巴塞罗那", "Barcelona", 41.39, 2.17),
        City("罗马", "Rome", 41.90, 12.50),
        City("维也纳", "Vienna", 48.21, 16.37),
        City("苏黎世", "Zurich", 47.38, 8.54),
        City("斯德哥尔摩", "Stockholm", 59.33, 18.07),
        City("纽约", "New York", 40.71, -74.01),
        City("洛杉矶", "Los Angeles", 34.05, -118.24),
        City("旧金山", "San Francisco", 37.77, -122.42),
        City("西雅图", "Seattle", 47.61, -122.33),
        City("芝加哥", "Chicago", 41.88, -87.63),
        City("波士顿", "Boston", 42.36, -71.06),
        City("华盛顿", "Washington DC", 38.91, -77.04),
        City("多伦多", "Toronto", 43.65, -79.38),
        City("温哥华", "Vancouver", 49.28, -123.12),
        City("墨西哥城", "Mexico City", 19.43, -99.13),
        City("圣保罗", "São Paulo", -23.55, -46.63),
        City("里约热内卢", "Rio de Janeiro", -22.91, -43.17),
        City("布宜诺斯艾利斯", "Buenos Aires", -34.60, -58.38),
        City("开罗", "Cairo", 30.04, 31.24),
        City("内罗毕", "Nairobi", -1.29, 36.82),
        City("开普敦", "Cape Town", -33.92, 18.42),
        City("约翰内斯堡", "Johannesburg", -26.20, 28.05),
        City("悉尼", "Sydney", -33.87, 151.21),
        City("墨尔本", "Melbourne", -37.81, 144.96),
        City("奥克兰", "Auckland", -36.85, 174.76)
    ).map { it to key(it.en) }

    /** Order by exact match, prefix, then substring. A blank query clears the suggestions. */
    fun search(query: String): List<City> {
        val term = key(query).removeSuffix("市")
        if (term.isEmpty()) return emptyList()
        val exact = mutableListOf<City>()
        val prefixes = mutableListOf<City>()
        val partials = mutableListOf<City>()
        for ((city, english) in cities) {
            when {
                city.zh == term || english == term -> exact += city
                city.zh.startsWith(term) || english.startsWith(term) -> prefixes += city
                term in city.zh || term in english -> partials += city
            }
        }
        return exact + prefixes + partials
    }
}
