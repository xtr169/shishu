#!/usr/bin/env python3
"""Negative checks on final APK resource/class sets; never modifies or executes an APK."""
import sys,zipfile
from inspect_apk import Dex,verify_hierarchy_assets
with zipfile.ZipFile(sys.argv[1]) as apk:
    names=set(apk.namelist())
    classes={descriptor for name in names if name.endswith('.dex') for descriptor,_ in Dex(apk.read(name)).classes()}
verify_hierarchy_assets(names,classes)
cases=[(names-{'prompts/knowledge.md'},classes)]
for name in ['KnowledgeProposal','KnowledgeReply','KnowledgeChange','KnowledgeRevision','KnowledgeSource','NodeDraft']:
    cases.append((names,classes-{('Lcn/shishu/core/'+name+'$$serializer;').encode()}))
for name in ['LegacyMethodFixture','LegacyConceptFixture']:
    cases.append((names,classes|{('Lcn/shishu/core/'+name+';').encode()}))
for assets,definitions in cases:
    try:verify_hierarchy_assets(assets,definitions)
    except AssertionError:pass
    else:raise AssertionError('Invalid knowledge APK accepted')
print(f'PASS {len(cases)} negative knowledge resource/serializer/test-fixture guard cases; APK untouched')
