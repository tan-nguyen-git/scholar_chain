package scholarchain.hadoop.dblp;

import org.apache.hadoop.io.LongWritable;
import org.apache.hadoop.io.Text;
import org.apache.hadoop.mapreduce.Mapper;

/** Java bridge for Hadoop's split-capable TextInputFormat and erased Mapper.run dispatch. */
public final class DblpCohortMapper extends Mapper<LongWritable, Text, Text, Text> {
  @Override
  public void map(LongWritable key, Text value, Mapper<LongWritable, Text, Text, Text>.Context context) {
    DblpMapperLogic$.MODULE$.mapCohortLine(key, value, context);
  }
}
