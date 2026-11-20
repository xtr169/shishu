package cn.shishu.core

import java.util.UUID

/** Synthetic old-version fixtures. Never packaged in the application. */
object LegacyConceptFixture {
    private fun seed(name: String, chapter: String, vararg aliases: String) = KnowledgePoint(
        id = UUID.nameUUIDFromBytes("shishu:knowledge:$name".toByteArray(Charsets.UTF_8)).toString(),
        name = name, chapter = chapter, aliases = aliases.toList(), source = "高中章节索引（非教材正文）", confidence = Confidence.CONFIRMED)
    val seeds = listOf(seed("导数与导函数", "函数与导数", "导数", "导函数"), seed("函数单调性", "函数与导数", "单调性"),
        seed("函数零点", "函数与导数", "零点"), seed("导数与极值", "函数与导数", "函数极值"),
        seed("等差数列", "数列"), seed("等比数列", "数列"), seed("椭圆", "圆锥曲线"), seed("双曲线", "圆锥曲线"),
        seed("抛物线", "圆锥曲线"), seed("三角恒等变换", "三角函数"), seed("条件概率", "概率与统计"), seed("空间向量", "立体几何"))

}
object LegacyMethodFixture {
    fun id(key: String) = Dialogues.stable("shishu:method-catalog:$key")
    private fun group(key: String, name: String, parent: String? = null) = KnowledgePoint(id(key), name,
        parentId = parent?.let(::id), type = if (parent == null) KnowledgeType.DOMAIN else KnowledgeType.TOPIC,
        source = "高中学习目录（组织节点，不评分）", confidence = Confidence.CONFIRMED)
    private fun method(key: String, name: String, parent: String, conditions: String, steps: String, pitfalls: String,
        aliases: List<String> = emptyList(), pending: Boolean = false) = KnowledgePoint(id(key), name, parentId = id(parent),
        type = KnowledgeType.METHOD, aliases = aliases, conditions = conditions, methods = steps, pitfalls = pitfalls,
        source = if (pending) "常见教学策略名；需结合用户教材/例题核对适用版本，不作为定理" else "高中通用解题策略摘要；应结合具体题目核对条件",
        confidence = Confidence.PENDING)
    val seeds: List<KnowledgePoint> = listOf(
        group("functions", "函数与导数"), group("derivative", "导数", "functions"), group("parameter", "含参函数", "derivative"),
        group("geometry", "解析几何"), group("conics", "圆锥曲线", "geometry"), group("sequence", "数列"),
        group("trig", "三角函数与解三角形"), group("vector", "平面向量与立体几何"), group("probability", "概率与统计"),
        group("algebra", "代数与不等式"), group("unclassified", "待归类资料"),
        method("endpoint", "端点效应", "parameter", "含参不等式在给定区间恒成立，端点可代入或可另作有限点验证。开区间不能直接代入不存在的端点。",
            "先核查定义域与端点是否取到；可取端点时代入得到必要条件，再用单调性/代数证明充分性。开端点若需排除参数，明确构造合法有限点并验证，不用极限替代。",
            "必要条件不等于充要条件；不得把开端点值当函数值，不得用‘无限接近显然’补证明。", pending = true),
        method("extrema-shift", "极值点偏移", "parameter", "涉及两根/极值点位置比较；须先证明相关根或极值点存在、区间与唯一性。",
            "按题目构造对称点比较、辅助函数或等价不等式，利用高中导数与单调性比较位置；取点须有限合法，逐一验证符号。",
            "这是策略名，无通用偏移公式；不同函数结论可能相反，不可套用高等数学中值定理。", pending = true),
        method("derivative-sign", "导数符号表判单调", "derivative", "函数在待讨论区间可导；分段与不可导点须单列。", "求定义域，分解或判断导数符号，列区间符号表，再写单调区间。", "导数为零的点不必是极值；不能跨越定义域断点。", listOf("导数符号表")),
        method("zero-bracket", "有限取点证明零点存在", "functions", "函数在有限闭区间连续，端点值异号。", "根据式子选易算且合法的有限点，解释选择；计算异号，使用零点存在定理。唯一性另以单调性等证明。", "不能省略连续性、合法取点或异号验证。"),
        method("parameter-separate", "分离参数求范围", "parameter", "可等价分离参数，除数符号明确；参数与变量范围确定。", "分离参数前讨论零因子和符号，用最值或逐区间比较给出范围，再验证端点和等号。", "未知符号不能直接除；最值未取得时区分上/下界与等号。"),
        method("homogenize", "圆锥曲线齐次化", "conics", "点满足已知二次曲线方程，目标表达式可借该等式转成同次式。", "把常数按曲线方程等价替换，整理同次项；选斜率或比值变量前讨论分母为零，再还原几何约束。", "不是任意表达式都可齐次化；丢失的零分母分支需单独验证。", listOf("圆锥曲线齐次化法", "齐次化")),
        method("vieta", "联立韦达求弦关系", "conics", "直线与曲线有两个合法交点，消元后二次项系数非零。", "联立消元，检查判别式及系数退化，再用根和根积表达弦中点、长度或斜率关系。", "判别式与垂直直线分支不能漏；韦达不自动保证交点合法。", listOf("联立韦达")),
        method("point-difference", "点差法求弦中点关系", "conics", "两端点满足同一二次曲线，弦端点不同。", "两式相减并因式分解，代入中点关系；除差量前单独处理为零情形，最后验证弦存在。", "点差式只是必要关系，不能省略交点存在条件。", listOf("点差法")),
        method("sequence-difference", "数列累加法", "sequence", "相邻项差有可求和表达式，初值明确。", "把相邻差从初值累加，核查首项与下标。", "注意求和范围与n=1。", listOf("累加法")),
        method("sequence-product", "数列累乘法", "sequence", "相邻比有可求积式，分母非零且初值明确。", "逐项相乘消去中间项，零项或符号分支单列。", "含零项不能随意作比。", listOf("累乘法")),
        method("telescoping", "裂项相消求和", "sequence", "通项可等价分成可相消的有限项，分母合法。", "先验证裂项恒等式，列首尾项确认抵消，给出有限和。", "不要漏首尾项与系数。", listOf("裂项相消")),
        method("shift-subtract", "错位相减求和", "sequence", "等差因子与等比因子乘积的有限和。", "乘公比后错位相减，处理首尾项，公比1另算。", "公比1不能除以1-q。", listOf("错位相减")),
        method("aux-angle", "辅助角化简", "trig", "a sin x+b cos x，a,b不同时为零。", "提出正振幅，按象限确定辅助角，再结合原区间分析。", "辅助角象限和自变量区间不可丢失。", listOf("辅助角公式")),
        method("cosine-law", "余弦定理解三角形", "trig", "非退化三角形，边角关系满足三角形约束。", "按已知边角选择余弦定理，核查边长正性与角范围。", "代数根需回到三角形条件。"),
        method("vector-dot", "向量数量积转长度角度", "vector", "向量坐标或长度夹角可用，夹角在合法范围。", "把垂直、投影或长度平方转成数量积，再代入坐标或几何关系。", "零向量不能定义夹角，长度与有向量不要混淆。"),
        method("normal-vector", "法向量求空间角", "vector", "已建空间直角坐标系，面内两方向不共线。", "由垂直方程求非零法向量，用数量积求角，并核对所求线面/二面角范围。", "法向量夹角不一定是所求二面角，需几何判断。"),
        method("conditional-count", "缩小样本空间求条件概率", "probability", "条件事件概率为正，计数法须保证等可能。", "确定条件样本空间，再数同时满足目标的结果或用交事件比值。", "不等可能结果不能只比个数。"),
        method("binomial", "二项分布建模", "probability", "固定次数、独立重复、每次成功概率相同的伯努利试验。", "先核查模型条件，再确定n,p和目标成功次数，写组合概率。", "不放回抽样通常不满足独立同概率。"),
        method("square-completion", "配方法求二次式范围", "algebra", "二次项系数非零，变量区间明确。", "配方，比较顶点与区间端点，分别处理开闭端点。", "顶点不在区间时不能直接取顶点值。", listOf("配方法")),
        method("amgm", "基本不等式取最值", "algebra", "各项非负且满足所用基本不等式条件。", "核查正性、定和或定积结构，验证等号能在定义域同时成立。", "等号不可取时不能称已取得最值。")
    )
    fun snapshot(s: Snapshot = Snapshot()) = s.copy(knowledgePoints = (s.knowledgePoints + seeds).distinctBy { it.id })
}
