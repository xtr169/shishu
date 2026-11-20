package cn.shishu.core

import kotlinx.serialization.encodeToString
import java.security.MessageDigest

/** Read-only SHA-256 fingerprints of unchanged schema1..5 presets. Never a creation vocabulary. */
object LegacyPresets {
    private val fingerprints = setOf(
        "bc609943e3fad0453936157df2714bb524ca41510fe9df100f9b0f032c2bdf4d",
        "25c4a7bab52bf2659a4e1443947a8eacc340281f8d57c19a846b277a8cc1c05b",
        "87ebcdec9ea1e4c7cc9ec7f5d5637f45fc5f0f356fad8484a108b8cc960d1d77",
        "b3b4550f2317880077b1096ce4789e96e2bc95dd08200bd3497e7508b5e7bd1a",
        "ac4d94aecacd486a7ad02cb98d970bee668296341818e4329479d4b1bf9f8947",
        "8cf307f8ef671f47610466c63740f4280d9dcd88b1d1e7f6793f7888e62c8ab8",
        "9795eb6193f2a0646583dab824c25c188c6de2aae8ebe26fb3c778d03c1e9558",
        "db0e5b43a28f3b6b4dd20e96a0ec14838d5bb4078bcd820cfd293142a153afa4",
        "1988f452fa04c78084c59bbf09fe9f31c96bd586ea96fc2c6c0951c46441dc00",
        "7398a11ce022027e19156f3abc40514faa55a9c2d69492010d58d7b6af0d0779",
        "71dcf4d134f3dd42fd89a87c31272fe931bc5193f275d81f3fddea238aa1b82c",
        "dacafbe7721729dfbc68c0f99bd521a45e17c009be1e687104f4bca5271fdce8",
        "ad0232ccfc154d6df0e7a5e4ac73cb00f0c5d46dbbdb139f1a9f359b09de77ce",
        "1904625599e5cdcf1f4b4d2b3dc74133f650424ed3a82b0ac445cd701ba36803",
        "067e8fe747ac94203b988c6586c062bfd0dc994b19987e3b00530725bc152c2a",
        "7af3d42efb993a6e648f8cbf3ceee0c836876b7f359ad4ca9fd1d787d4b30437",
        "57ee3cdd00aa51db81b0591e21e0b9d1d9ce8e65ad4fc56165c4d05d8d13aec4",
        "57da124f9c992ad240aced9056b818bead393cdb4f6c1c8dfebcae5c8b200ed9",
        "ef4e5aea7ff1c41e5062691ccf5f8f44cbc9b405ba69bea2d1bd49854889e5eb",
        "0ad61c6f194d0b9c7b51a2724252c3919003ef1f7ea196e206ca0038d250e76a",
        "3eee867eea697488edbb683cd7acb057ffb7dc6084faa472c067dd524ecb21f9",
        "6269bbf95fe494ba51430e152f790d4d17f998efef8d4570f2690eba610a47b4",
        "993a65fc4b6e913a737dd44bfa82bee8455f246725a4bb0de4a4cff5237ad356",
        "505e263056b203f8e72e2d332afc0bdc7fe7a2dbd62ac47b49c7b82c14924097",
        "0fc078ee8b758fa5a6e9fe8df230e60b5e75c42056a53e0183d986bdb2e58d40",
        "f8438ce1af44009054e6de5d9b5f53d80ed7b069fba6025be63e5140fc981b1e",
        "44088d1d23a874d979e0e3fc9857be56589093061933f167615cfdd394d74c84",
        "bcab5a8bfca567ef6579607bbd11b3414cc367a1490ab6acf39acfd17b57fb1d",
        "d0754d3791d07d8d0239b9ca234bf61c4f5f1cf0170aef4ab58e0c6a953d51b9",
        "a3acb9d84153a38edd653d869c8a913901e08131783603039c35c93c526133ed",
        "eaeefa6eedbc100fe07968e42d65f45396c0e4e9dea94a62185f3840c46eb553",
        "96b8cd7aadb0c938218d1b5522162326934af2fd1c9baa8b4ee5bbb1af24970c",
        "2b4dbdf776aa72cf86b1527609a2d784c26e8d0a4ffb096ad5dfa60a38586d6b",
        "a611c954806b89d008e41145ff81b51b2a01b5008de547c434cc23fd3db675d9",
        "12f962f0f37ef064b5f4c645ee149b4b34a42e3ec6679db4e4acbaeb17ad18c7",
        "c4351da590c027d2a884224700a25c187655f594273d3eabed70a6c295fe9e40",
        "5c11918f39583660152ad4063cfcb909df8b0e943415e2ca7119428431d71503",
        "103624a3749e1deab1a57ae74ceae0a808b8b72e2d4acf75e1f1f3c4b0b823f6",
        "238fba21fb4a29205f53e6bc0f4d21304f0a11c06885b24054bf3456d968ff16",
        "8124636cd2226f1554daa1672a0e4c86a61f64785d85c5e1a3ca67dd9d42d531",
        "5c76d744372cce16407f87b613ac2f558ecd11c2fe4c7a3160052ae77f1da584",
        "e9f951c26b1229c9eb87c79b5fd5e669218db25b4ba8fbe48b7cac593e3794cf",
        "f8d1d00f71b7b2039de4bccebbd7001779604ffa4cb2698648c9354fc071ac5f",
        "b367f799b50f5a7998441c63826cd0d3e202c10d247288bcce34cf3aebf52f43",
        "e491aa3ac4f6a1756ed5ed2170b7c88f212650b8ea5ac6a17200e2a91bc1a22b",
        "37331e3e230afc8bb54da0f3bdcb38cf4e207c2fa3c5bd72c300d7dacdc3eb71",
        "6d0a1d796a2752f7f2e128a15770b16ba1e0b1d41d06ebd7bcf6a70267fbbdf5",
        "f212f7f3b9f9b076e503186608bc44f8164af72c4bc89030ffd229e5e8dd8c98",
        "4d51beaf92583dcc8ae12929027881801cc2b3a160de6885ddb2ea534527977a",
        "ccf176bad3960f5d0f9d688af5cd24505bb7ac1358971475dd9fc4a5b6d85bb5",
        "e4345a936191efdb785d88b79aee1263d68317de52009757d07045d4a89f9a94",
        "1e0aee0967f7aaa85e108eae622f3e6c602759776959580e1b108ef417d7dbdb",
        "f88125c5912af3d36d0caad2bea3ccdec31f418f605ce5d65c62d63c55d7e420",
        "e92411aadd3eaab41c02a92d2c05686417c5d2d27fa3f184e2976798acd7e04a",
        "b26a4af5967b2092f319207470712ae812dce2af9efeb7bb40d0fa8084495506",
    )
    fun unchanged(p: KnowledgePoint): Boolean = p.active && p.revision == 1L && !p.userEdited &&
        MessageDigest.getInstance("SHA-256").digest(codec.encodeToString(p).toByteArray()).joinToString("") { "%02x".format(it) } in fingerprints
    fun unused(s: Snapshot): List<KnowledgePoint> {
        // Conservative: any ID or name mentioned in any persisted material, task, revision or evidence protects it.
        // Exclude unchanged presets' own definitions, but include edited/custom node text as personal material.
        val references = codec.encodeToString(s.copy(knowledgePoints=s.knowledgePoints.filterNot(::unchanged)))
        val removable = s.knowledgePoints.filter { unchanged(it) && it.id !in references &&
            (it.aliases+it.name).none { name -> codec.encodeToString(name).removeSurrounding("\"") in references } }.map {it.id}.toMutableSet()
        var changed=true
        while(changed) {
            changed=false
            s.knowledgePoints.filter {it.id !in removable}.forEach {p->
                (listOfNotNull(p.parentId)+p.crossParents+p.supersededBy).forEach {id->if(removable.remove(id))changed=true}
            }
        }
        return s.knowledgePoints.filter {it.id in removable}
    }
    fun proposeCleanup(s: Snapshot): Snapshot {
        val unused=unused(s);val ids=unused.map {it.id}.toSet()
        require(unused.isNotEmpty()) { "没有可可靠认定为未使用且未修改的旧预置；现有个人知识全部保留" }
        val roots=unused.filter {it.parentId !in ids && it.crossParents.none {parent->parent in ids}}.take(KnowledgeChanges.MAX_CHANGES)
        require(roots.isNotEmpty())
        val next=KnowledgeActions.propose(s,"清理未使用的旧预置：从活动树归档，保留稳定ID与历史",
            roots.map {KnowledgeChange(KnowledgeOperation.ARCHIVE,"旧预置精确指纹匹配，且没有资料/事件/链接/历史/保留后代引用",ref=it.id,expectedRevision=it.revision,subtree=true)},roots.map {it.id})
        val proposal=next.knowledgeProposals.last()
        val affected=KnowledgeChanges.preview(next,proposal).before.map {it.id}
        return next.copy(knowledgeProposals=next.knowledgeProposals.map {if(it.id==proposal.id)it.copy(cleanupIds=affected)else it})
    }
}
