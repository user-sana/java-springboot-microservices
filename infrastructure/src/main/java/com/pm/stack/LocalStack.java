package com.pm.stack;

import software.amazon.awscdk.*;
import software.amazon.awscdk.services.appmesh.HealthCheckConfig;
import software.amazon.awscdk.services.ec2.*;
import software.amazon.awscdk.services.ec2.InstanceType;

import software.amazon.awscdk.services.ecs.*;
import software.amazon.awscdk.services.ecs.Protocol;
import software.amazon.awscdk.services.ecs.patterns.ApplicationLoadBalancedFargateService;
import software.amazon.awscdk.services.globalaccelerator.endpoints.ApplicationLoadBalancerEndpoint;
import software.amazon.awscdk.services.logs.LogGroup;
import software.amazon.awscdk.services.logs.RetentionDays;
import software.amazon.awscdk.services.rds.*;
import software.amazon.awscdk.services.route53.CfnHealthCheck;
import software.amazon.awscdk.services.msk.CfnCluster;

import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static software.amazon.awscdk.services.ecs.CfnCluster.*;

public class LocalStack extends Stack {
    private final Vpc vpc;
    private final Cluster ecsCluster;
   public LocalStack(final App Scope, final String id , final StackProps props)
   {
       super(Scope, id, props);
       this.vpc =createVpc();

       DatabaseInstance authServiceDb =
               createDatabase("AuthServiceDb","auth-service-db");
       DatabaseInstance patientServiceDb =
               createDatabase("PatientServiceDb","patient-service-db");

       CfnHealthCheck authServiceDbHealthCheck =
               createDbHealthCheck(authServiceDb,"AuthServiceDbHealthCheck");
       CfnHealthCheck patientServiceDbHealthCheck =
               createDbHealthCheck(patientServiceDb,"PatientServiceDbHealthCheck");

       CfnCluster mskCluster = createMskCluster();
       this.ecsCluster = createEcsCluster();

       FargateService authService = createFargateService("AuthService",
               "auth-service",
               List.of(4005),
               authServiceDb,
              Map.of("JWT_SECRET","mZt4b3R1k1p9Fq3vH7yQx8sW2vC+eDfGhJkLmN0oPqRrS5tVwXyZ"));

               authService.getNode().addDependency(authServiceDbHealthCheck);
               authService.getNode().addDependency(authServiceDb);

       FargateService billingService = createFargateService("BillingService" ,
              "billing-service" ,
               List.of(4001,9001),
               null,
               null);

       FargateService analyticsService = createFargateService("AnalyticsService",
               "analytics-service",
               List.of(4002),
                 null,
               null);
       analyticsService.getNode().addDependency(mskCluster);
       //Before deploying the Analytics Service, make sure the Kafka Cluster (mskCluster) is created and running.

       FargateService patientService = createFargateService("PatientService",
               "patient-service"
              ,List.of(4000),
               patientServiceDb,
               Map.of(
                 "BILLING_SERVICE_ADDRESS" ,"host.docker.internal",
                 "BILLING_SERVICE_GRPC_PORT","9001"
               ));
       patientService.getNode().addDependency(patientServiceDb);//Database is created
       patientService.getNode().addDependency(patientServiceDbHealthCheck);//Database is healthy
       patientService.getNode().addDependency(billingService);//Billing Service (for GRPC) is up
       patientService.getNode().addDependency(mskCluster);//Kafka (MSK) cluster is running

       createApiGatewayService();
   }

   private Vpc createVpc()
   {
       return Vpc.Builder
               .create(this,"PatientManagementVPC") //this refer to loaclstact ehich extends stack
       //PatientManagementVPC" → internal ID for CDK tracking
               .vpcName("PatientManagementVPC")
               .maxAzs(2)
               .build();
   }

   private DatabaseInstance createDatabase(String id ,String dbName)
   {
       return DatabaseInstance.Builder
               .create(this, id)
               .engine(DatabaseInstanceEngine
                       .postgres(PostgresInstanceEngineProps.builder()
                               .version(PostgresEngineVersion.VER_17_2)
                               .build()))
               .vpc(vpc)
               .instanceType(InstanceType.of(InstanceClass.BURSTABLE2,InstanceSize.MICRO))
               .allocatedStorage(20)
               .credentials(Credentials.fromGeneratedSecret("admin_user"))
               .databaseName(dbName)
               .removalPolicy(RemovalPolicy.DESTROY)
               .build();
   }
 private CfnHealthCheck createDbHealthCheck(DatabaseInstance db,String id)
 {
     return CfnHealthCheck.Builder
             .create(this,id)
             .healthCheckConfig(CfnHealthCheck.HealthCheckConfigProperty
                     .builder()
                     .type("TCP")
                     .port(Token.asNumber(db.getDbInstanceEndpointPort()))
                     .ipAddress(db.getDbInstanceEndpointAddress())
                     .requestInterval(30)
                     .failureThreshold(3)
                     .build())
             .build();
 }

   private CfnCluster createMskCluster()
   {
     return CfnCluster.Builder
             .create(this,"MskCluster")
             .clusterName("kafka-cluster")
             .kafkaVersion("2.8.0")
             .numberOfBrokerNodes(1)
             .brokerNodeGroupInfo(CfnCluster.BrokerNodeGroupInfoProperty.builder()
                     .instanceType("kafka.m5.xlarge")
                     .clientSubnets(vpc.getPrivateSubnets().stream().map(ISubnet::getSubnetId).collect(Collectors.toList()))
                     .brokerAzDistribution("DEFAULT")
                     .build())
             .build();


   }
   //auth-service.patient-management.local(means one container can find other using name without Ip addresses)
   private Cluster createEcsCluster()
   {
       return Cluster.Builder
               .create(this,"PatientManagementCluster")
               .defaultCloudMapNamespace(CloudMapNamespaceOptions.builder()
                       .name("patient-management.local")
                       .build())
               .build();
   }

   public FargateService createFargateService(
           String id,
           String imageName,
           List<Integer> ports,
           DatabaseInstance db,
           Map<String,String> additionalEnvVars
   )
   {
       FargateTaskDefinition taskDefinition = FargateTaskDefinition.Builder
               .create(this , id + "Task")
               .cpu(256)
               .memoryLimitMiB(512)
               .build();

       ContainerDefinitionOptions.Builder containerOptions = ContainerDefinitionOptions.builder()
               .image(ContainerImage.fromRegistry(imageName))
               .portMappings(ports.stream()
                       .map(port->PortMapping
                               .builder()
                               .containerPort(port)
                               .hostPort(port)
                               .protocol(Protocol.TCP)
                               .build())
                       .toList())
               .logging(LogDriver.awsLogs(AwsLogDriverProps.builder()
                               .logGroup(LogGroup.Builder.create(this,id +"LogGroup")
                                       .logGroupName("/ecs/" + imageName)
                                       .removalPolicy(RemovalPolicy.DESTROY)
                                       .retention(RetentionDays.ONE_DAY)
                                       .build())
                               .streamPrefix(imageName)
                       .build()));
       Map<String , String> envVars = new HashMap<>();
       envVars.put("SPRING_KAFKA_BOOTSTRAP_SERVERS","localhost.localstack.cloud:5410,localhost.localstack.cloud:5411,localhost.localstack.cloud:5412");
       if(additionalEnvVars!=null)
       {
           envVars.putAll(additionalEnvVars);
       }
       if(db!=null)
       {
           envVars.put("SPRING_DATASOURCE_URL", "jdbc:postgresql://%s:%s/%s-db".formatted(
                   db.getDbInstanceEndpointAddress(),
                   db.getDbInstanceEndpointPort(),
                   imageName
           ));
           envVars.put("SPRING_DATASOURCE_USERNAME", "username");
           envVars.put("SPRING_DATASOURCE_PASSWORD", db.getSecret().secretValueFromJson("password").toString());
           envVars.put("SPRING_JPA_HIBERNATE_DDL_AUTO","update");
           envVars.put("SPRING_SQL_INIT_MODE","always");
           envVars.put("SPRING_DATASOURCE_HIKARI_INITIALIZATION_FAIL_TIMEOUT","60000");

       }
       containerOptions.environment(envVars);
       taskDefinition.addContainer(imageName + "Conatiner",containerOptions.build());
       return FargateService.Builder.create(this,id)
               .taskDefinition(taskDefinition)
               .cluster(ecsCluster)
               .assignPublicIp(false)
               .serviceName(imageName)
               .build();
   }
    private void createApiGatewayService()
    {
        FargateTaskDefinition taskDefinition = FargateTaskDefinition.Builder
                .create(this , "APIGatewayTaskDefinition")
                .cpu(256)
                .memoryLimitMiB(512)
                .build();
        ContainerDefinitionOptions containerOptions = ContainerDefinitionOptions.builder()
                .image(ContainerImage.fromRegistry("api-gateway"))
                .environment(Map.of(
                        "SPRING_PROFILES_ACTIVE","prod",
                            "AUTH_SERVICE_URL","http://host.docker.internal:4005"
                ))//profiles is used for application .yml file use application .yml file for prod
                .portMappings(List.of(4004).stream()
                        .map(port->PortMapping
                                .builder()
                                .containerPort(port)
                                .hostPort(port)
                                .protocol(Protocol.TCP)
                                .build())
                        .toList())
                .logging(LogDriver.awsLogs(AwsLogDriverProps.builder()
                        .logGroup(LogGroup.Builder.create(this,"ApiGatewayLogGroup")
                                .logGroupName("/ecs/api-gateway")
                                .removalPolicy(RemovalPolicy.DESTROY)
                                .retention(RetentionDays.ONE_DAY)
                                .build())
                        .streamPrefix("api-gateway")
                        .build()))
                .build();

        taskDefinition.addContainer("APIGatewayContainer",containerOptions);

        //ALB: receives request from outside world(from clients)
        ApplicationLoadBalancedFargateService apiGateway =
                ApplicationLoadBalancedFargateService.Builder
                        .create(this,"ApiGatewayService")
                        .cluster(ecsCluster)
                        .serviceName("api-gateway")
                        .taskDefinition(taskDefinition)
                        .desiredCount(1)//ECS makes sure exactly 1 container is running.
                        .healthCheckGracePeriod(Duration.seconds(60))//Waits 60 seconds after task start before marking it as healthy/unhealthy.
                        .build();
    }


   public static void main(final String [] args)
   {
       App app = new App(AppProps.builder().outdir("./cdk.out").build());

       StackProps props = StackProps.builder()
               .synthesizer(new BootstraplessSynthesizer())
               .build();

       new LocalStack(app, "localstack", props);
       app.synth();
       System.out.println("App synthesizing in progress...");
   }


}
