import * as echarts from 'echarts/core';
import {BarChart, LineChart, PieChart} from 'echarts/charts';
import {GraphicComponent, GridComponent, LegendComponent, TooltipComponent} from 'echarts/components';
import {CanvasRenderer} from 'echarts/renderers';
import EChartsReactCore from 'echarts-for-react/lib/core';

echarts.use([
    BarChart,
    LineChart,
    PieChart,
    GraphicComponent,
    GridComponent,
    LegendComponent,
    TooltipComponent,
    CanvasRenderer,
]);

export default function ReactECharts(props: React.ComponentProps<typeof EChartsReactCore>) {
    return <EChartsReactCore {...props} echarts={echarts}/>;
}
