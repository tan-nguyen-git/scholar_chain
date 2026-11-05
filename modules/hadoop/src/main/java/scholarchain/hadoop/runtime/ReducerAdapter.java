package scholarchain.hadoop.runtime;

import java.io.IOException;
import org.apache.hadoop.io.Text;
import org.apache.hadoop.mapreduce.Reducer;

/** Hadoop-visible reducer; the logic class is named in the job conf. */
public final class ReducerAdapter extends Reducer<Text, Text, Text, Text> {
  private ReduceTask task;

  @Override
  protected void setup(Reducer<Text, Text, Text, Text>.Context context) {
    task = Glue$.MODULE$.reduceTask(context);
  }

  @Override
  public void reduce(Text key, Iterable<Text> values, Reducer<Text, Text, Text, Text>.Context context) {
    task.reduce(key, values);
  }

  @Override
  protected void cleanup(Reducer<Text, Text, Text, Text>.Context context)
      throws IOException, InterruptedException {
    task.close();
  }
}
