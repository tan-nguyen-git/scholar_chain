```text
STATUS: BLOCKED-ON  
OWNER: hadoop-engineer  
WORK ORDER: Implement bounded DBLP XML normalization with shared records, provenance, rejection output, counters, and a local sample integration test.  
FILES CREATED:
- `modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/DblpXmlInputFormat.scala`
- `modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/DblpXmlParser.scala`
- `modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/DblpMapReduce.scala`
- `modules/hadoop/src/main/resources/scholarchain/hadoop/dblp/dblp-2023-06-28.dtd`
- `modules/hadoop/src/test/scala/scholarchain/hadoop/dblp/DblpMapReduceSpec.scala`  
FILES MODIFIED: None  
COMMANDS RUN:
- `sbt -batch "hadoop/test"` — compilation succeeded; the local integration test failed.
- `git diff --check -- modules/hadoop` — exit 0, no whitespace errors.  
TEST RESULTS: The integration test expects one output file, 5 accepted works, 13 author mentions, and 2 rejected works. It fails at the first counter assertion: `0 did not equal 1`.  
VALIDATION RESULTS: The observed output is one identity-mapped record containing the raw XML rather than normalized output. The submitted job configuration reports `mapred.mapper.class=null`, `mapred.mapper.new-api=true`, `JobConf.getUseNewMapper=true`, and `mapreduce.job.map.class=scholarchain.hadoop.dblp.DblpXmlMapper`; nevertheless, LocalJobRunner does not invoke the custom mapper. The bounded input reader has a 1 MiB cap. Name hashes are not used as person IDs; source author IDs remain absent when no true person key is present. Intended output is newline-delimited JSON with a record type, input path, and validated core record or rejection details.  
ASSUMPTIONS: The checked-in DBLP sample's record key is sufficient source-record provenance; input path is included in output metadata.  
RISKS: Mapper behavior and normalized record counts are unverified. This cannot support a distributed-scale claim.  
MANUAL ACTION REQUIRED: None.  
BLOCKED-ON OWNER: Hadoop engineer/orchestrator to resolve why LocalJobRunner ignores the configured mapper, then rerun the integration test and `sbt check`.  
BLOCKED-ON EVIDENCE: `hadoop/test` repeatedly observed one identity output record and zero custom counters despite the submitted mapper class and new-API settings.  
NEXT GATE: Resolve the LocalJobRunner mapper selection issue, pass the sample integration test with observed counts and checksum, then run `sbt check`.
```
