package scholarchain.hadoop.runtime;

import java.io.IOException;
import org.apache.hadoop.io.LongWritable;
import org.apache.hadoop.io.Text;
import org.apache.hadoop.mapreduce.Mapper;

/** Hadoop-visible mapper over (byte offset, text) input; the logic class is named in the job conf. */
public final class OffsetMapperAdapter extends Mapper<LongWritable, Text, Text, Text> {
  private OffsetTask task;

  @Override
  protected void setup(Mapper<LongWritable, Text, Text, Text>.Context context) {
    task = Glue$.MODULE$.offsetTask(context);
  }

  @Override
  public void map(LongWritable key, Text value, Mapper<LongWritable, Text, Text, Text>.Context context) {
    task.map(key.get(), value.toString());
  }

  @Override
  protected void cleanup(Mapper<LongWritable, Text, Text, Text>.Context context)
      throws IOException, InterruptedException {
    task.close();
  }
}
