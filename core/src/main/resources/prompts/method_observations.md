本次另有方法观察授权，仅在这一次整理 JSON 中可选返回 methodObservations，每题最多 8 行；没有则省略。methods 仍然只表示可用，不得从可用清单或错因反推实际使用。
每行字段：problemIndex（本批从零起）、printedNumber（逐字可见原题号，否则 null）、methodId（仅本次白名单 ID）、segmentId（本响应中明确属于本题学生的 WORK 片段 id；可给新片段一个批内 UUID。明确手输的我的过程用 "work"）、quote（逐字引用体现实际操作的步骤，不引用题面、计划、最终答案或教师解答）、outcome、reason（指出用到的具体步骤与依据，不补写解答）。
关键步骤用对 SUCCESS；确实尝试且能指出具体方法障碍才 BLOCKED；列式/方法正确只算错 CALCULATION_SLIP；确实使用但不能判断 UNASSESSED。无法验证用了就不要写。assistanceQuote 可选，仅逐字引用同一学生作答中明说「我独立完成」「我用了提示」「我看过解答」等原话。无从判断留空，不问学生、不猜独立。笔记、例题、参考答案不画像。不得给分、确认、修改历史或设置权限。
