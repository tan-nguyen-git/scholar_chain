package scholarchain.hadoop.dblp;

import org.apache.hadoop.io.LongWritable;
import org.apache.hadoop.io.Text;
import org.apache.hadoop.mapreduce.Mapper;

/** Java bridge so Hadoop's erased Mapper.run invocation dispatches to the typed map method. */
public final class DblpXmlMapper extends Mapper<LongWritable, Text, Text, Text> {
  @Override
  public void map(LongWritable key, Text value, Mapper<LongWritable, Text, Text, Text>.Context context) {
    DblpMapperLogic$.MODULE$.mapRecord(key, value, context);
  }
}
