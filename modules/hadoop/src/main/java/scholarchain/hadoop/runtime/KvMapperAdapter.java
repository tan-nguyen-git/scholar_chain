package scholarchain.hadoop.runtime;

import java.io.IOException;
import org.apache.hadoop.io.Text;
import org.apache.hadoop.mapreduce.Mapper;

/** Hadoop-visible mapper over key/value text lines written by an earlier job. */
public final class KvMapperAdapter extends Mapper<Text, Text, Text, Text> {
  private KvTask task;

  @Override
  protected void setup(Mapper<Text, Text, Text, Text>.Context context) {
    task = Glue$.MODULE$.kvTask(context);
  }

  @Override
  public void map(Text key, Text value, Mapper<Text, Text, Text, Text>.Context context) {
    task.map(key.toString(), value.toString());
  }

  @Override
  protected void cleanup(Mapper<Text, Text, Text, Text>.Context context)
      throws IOException, InterruptedException {
    task.close();
  }
}
